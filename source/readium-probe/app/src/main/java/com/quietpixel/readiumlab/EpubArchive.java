package com.quietpixel.readiumlab;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.text.Normalizer;
import java.util.*;
import java.util.zip.*;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.*;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;

/** Stages selected EPUB bytes without extracting archive members anywhere.
 * Files are immutable by edition SHA-256; a failed import never changes an existing edition.
 */
public final class EpubArchive {
    private static final long MAX_INPUT=128L*1024*1024, MAX_EXPANDED=768L*1024*1024;
    private static final long MAX_ENTRY=128L*1024*1024, MAX_METADATA=2L*1024*1024, MAX_MARKUP=8L*1024*1024;
    private static final int MAX_ENTRIES=10000;
    private static final String MIME="application/epub+zip";
    private static final String FILE="book.epub", LABEL="title.txt";
    private static final String POLICY="quiet-epub-passive-3";
    private static final String CONTAINER_NS="urn:oasis:names:tc:opendocument:xmlns:container", OPF_NS="http://www.idpf.org/2007/opf";
    public static final class ImportError extends IOException { ImportError(String s){super(s);} }
    public record Edition(String id,Path file,String title) {}
    public static final class Stage implements AutoCloseable {
        private final Path root,temp,book;
        private final String digest;
        private boolean committed;
        Stage(Path root, Path temp, Path book,String digest){this.root=root;this.temp=temp;this.book=book;this.digest=digest;}
        public String id(){return digest;}
        public Path file(){return book;}
        /** Caller must first verify the publication with the real parser. Never replaces a book. */
        public Edition commit(String title)throws IOException{
            if(committed)throw new IOException("Already committed");
            if(!hash(book).equals(digest))throw new ImportError("Staged EPUB changed; not committed.");
            Path dst=root.resolve(digest);
            if(Files.exists(dst,LinkOption.NOFOLLOW_LINKS)){
                Edition old=readEdition(dst);
                if(!hash(old.file()).equals(digest))throw new ImportError("Existing edition is damaged; left untouched.");
                writeAdmission(old.file(),digest);
                close();committed=true;return old;
            }
            String label=cleanTitle(title);
            try(FileOutputStream output=new FileOutputStream(temp.resolve(LABEL).toFile())){
                output.write(label.getBytes(StandardCharsets.UTF_8));output.getFD().sync();
            }
            // Stamp applies only to the validated immutable bytes, never an author-provided archive member.
            writeAdmission(book,digest);
            // Same directory/filesystem. Atomically make a complete, validated edition visible.
            Files.move(temp,dst,StandardCopyOption.ATOMIC_MOVE);
            committed=true;return new Edition(digest,dst.resolve(FILE),label);
        }
        @Override public void close()throws IOException{
            if(committed)return;
            Files.deleteIfExists(temp.resolve(LABEL));
            Files.deleteIfExists(admissionPath(book));
            Files.deleteIfExists(book);
            Files.deleteIfExists(temp);
        }
    }
    private static MessageDigest sha(){try{return MessageDigest.getInstance("SHA-256");}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}}
    private static String hex(byte[] bytes){
        StringBuilder b=new StringBuilder(bytes.length*2);String digits="0123456789abcdef";
        for(byte x:bytes){b.append(digits.charAt((x>>>4)&15)).append(digits.charAt(x&15));}
        return b.toString();
    }
    public static String hash(Path file)throws IOException{
        MessageDigest md=sha();byte[] buf=new byte[65536];long count=0;
        try(InputStream in=Files.newInputStream(file)){int n;while((n=in.read(buf))!=-1){
            count+=n;if(count>MAX_INPUT)throw new ImportError("EPUB exceeds 128 MiB limit.");md.update(buf,0,n);
        }}return hex(md.digest());
    }
    private static Path admissionPath(Path file){return file.resolveSibling(file.getFileName()+".admission");}
    private static String stamp(String edition){return POLICY+"\n"+edition+"\n";}
    private static void writeAdmission(Path file,String edition)throws IOException{
        Path marker=admissionPath(file),dir=marker.getParent();
        Path temp=Files.createTempFile(dir,".admission-",".tmp");
        try{
            try(FileOutputStream out=new FileOutputStream(temp.toFile())){
                out.write(stamp(edition).getBytes(StandardCharsets.US_ASCII));out.getFD().sync();
            }
            Files.move(temp,marker,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(temp);}
    }
    /** The app-private receipt caches only admission version and exact SHA. Every open still
     * checks the actual file hash. Older receipts are revalidated before author content renders;
     * a rejected book is never removed or altered. No archive member can become a receipt. */
    public static void verifyAdmission(Path file,String expectedEdition)throws IOException{
        if(expectedEdition==null||!expectedEdition.matches("[a-f0-9]{64}")||!hash(file).equals(expectedEdition))
            throw new ImportError("Stored EPUB has changed; original record preserved.");
        Path marker=admissionPath(file);
        if(Files.isRegularFile(marker,LinkOption.NOFOLLOW_LINKS)&&Files.size(marker)<=256){
            try{if(Files.readString(marker,StandardCharsets.US_ASCII).equals(stamp(expectedEdition)))return;}
            catch(IOException ignored){/* Invalid or unreadable cache is not permission to render. */}
        }
        validate(file);
        // If caching fails, content has still passed the full gate; future opens revalidate.
        try{writeAdmission(file,expectedEdition);}catch(IOException ignored){}
    }
    /** Input comes only from system-selected URI. Caller owns input stream and closes it. */
    public static Stage stage(InputStream input,Path root)throws IOException{
        Files.createDirectories(root);
        Path dir=Files.createTempDirectory(root,".import-"),file=dir.resolve(FILE);
        boolean ok=false;
        try{
            MessageDigest digest=sha();byte[] buf=new byte[65536];long count=0;
            try(FileOutputStream output=new FileOutputStream(file.toFile())){
                // Distinguish a downloaded PDF from a corrupted EPUB without guessing by extension.
                byte[] prefix=new byte[5];int head=0;
                while(head<prefix.length){int v=input.read();if(v<0)break;prefix[head++]=(byte)v;}
                if(head==0)throw new ImportError("The selected file is empty. Download a complete EPUB copy.");
                if(head==5&&new String(prefix,StandardCharsets.US_ASCII).equals("%PDF-"))
                    throw new ImportError("PDF is not supported yet. Choose an unprotected EPUB.");
                digest.update(prefix,0,head);output.write(prefix,0,head);count=head;
                int n,emptyReads=0;while((n=input.read(buf))!=-1){
                    if(n==0){if(++emptyReads>=16)throw new ImportError("Selected file could not be read. Choose a local copy.");continue;}
                    emptyReads=0;count+=n;if(count>MAX_INPUT)throw new ImportError("EPUB exceeds 128 MiB limit.");
                    digest.update(buf,0,n);output.write(buf,0,n);
                }output.getFD().sync();
            }
            validate(file);
            Stage result=new Stage(root,dir,file,hex(digest.digest()));ok=true;return result;
        }finally{if(!ok){Files.deleteIfExists(file);Files.deleteIfExists(dir);}}
    }
    public static List<Edition> list(Path root)throws IOException{
        if(!Files.isDirectory(root))return List.of();
        List<Edition> out=new ArrayList<>();
        try(DirectoryStream<Path> dirs=Files.newDirectoryStream(root)){
            for(Path dir:dirs){
                if(!dir.getFileName().toString().matches("[a-f0-9]{64}"))continue;
                try{out.add(readEdition(dir));}catch(IOException ignored){/* An incomplete/corrupt edition is never auto-deleted. */}
            }
        }
        out.sort(Comparator.comparing(Edition::title,String.CASE_INSENSITIVE_ORDER).thenComparing(Edition::id));
        return List.copyOf(out);
    }
    private static Edition readEdition(Path dir)throws IOException{
        String id=dir.getFileName().toString();
        Path book=dir.resolve(FILE),label=dir.resolve(LABEL);
        if(!id.matches("[a-f0-9]{64}")||!Files.isDirectory(dir,LinkOption.NOFOLLOW_LINKS)||
            !Files.isRegularFile(book,LinkOption.NOFOLLOW_LINKS)||!Files.isRegularFile(label,LinkOption.NOFOLLOW_LINKS)||
            Files.size(label)>4096||Files.size(book)>MAX_INPUT)throw new ImportError("Invalid stored edition; left untouched.");
        return new Edition(id,book,cleanTitle(Files.readString(label,StandardCharsets.UTF_8)));
    }
    private static String cleanTitle(String input){
        if(input==null)return "Untitled EPUB";
        String s=input.replaceAll("[\\p{Cntrl}]", " ").strip().replaceAll("\\s+"," ");
        if(s.isEmpty())s="Untitled EPUB";
        int cp=s.codePointCount(0,s.length());
        return cp<=160?s:s.substring(0,s.offsetByCodePoints(0,160));
    }
    private static String safeName(String name)throws ImportError{
        if(name==null||name.isBlank()||name.length()>512||name.startsWith("/")||name.contains("\\")||
           name.contains(":")||name.matches("(?s).*[\\p{Cntrl}].*")||
           name.toLowerCase(Locale.ROOT).matches("(?s).*%(?:25)*(2e|2f|5c|00).*"))
            throw new ImportError("Unsafe EPUB entry path.");
        String n=name.endsWith("/")?name.substring(0,name.length()-1):name;
        for(String part:n.split("/",-1))if(part.isEmpty()||part.equals(".")||part.equals(".."))
            throw new ImportError("Unsafe EPUB entry path.");
        return Normalizer.normalize(n,Normalizer.Form.NFC);
    }
    private static void validate(Path file)throws IOException{
        try(ZipFile zip=new ZipFile(file.toFile())){
            if(zip.size()<3||zip.size()>MAX_ENTRIES)throw new ImportError("Invalid EPUB archive size.");
            Set<String> names=new HashSet<>(),fileNames=new HashSet<>(),markup=new LinkedHashSet<>(),fonts=new HashSet<>(),styles=new LinkedHashSet<>();long expanded=0;
            Enumeration<? extends ZipEntry> entries=zip.entries();
            byte[] buf=new byte[65536];
            while(entries.hasMoreElements()){
                ZipEntry e=entries.nextElement();String name=safeName(e.getName());
                if(!names.add(name))throw new ImportError("Duplicate EPUB entry.");
                if(e.isDirectory()){
                    if(e.getSize()!=0||e.getCompressedSize()<0)throw new ImportError("Invalid EPUB directory entry.");
                    continue;
                }
                fileNames.add(name);
                String lower=name.toLowerCase(Locale.ROOT);
                if(lower.endsWith(".js")||lower.endsWith(".mjs")||lower.endsWith(".wasm"))
                    throw new ImportError("This EPUB needs active scripts; only passive offline EPUBs are supported.");
                if(lower.endsWith(".xhtml")||lower.endsWith(".html")||lower.endsWith(".htm")||lower.endsWith(".svg")||lower.endsWith(".ncx")||lower.endsWith(".smil"))
                    markup.add(e.getName());
                if(lower.endsWith(".css"))styles.add(e.getName());
                if(e.getSize()<0||e.getSize()>MAX_ENTRY||e.getCompressedSize()<0)
                    throw new ImportError("Oversized or invalid EPUB entry.");
                // Don't decompress a suspiciously extreme member. Total actual expansion is independently bounded.
                if(e.getSize()>8L*1024*1024&&e.getSize()>500L*Math.max(1,e.getCompressedSize()))
                    throw new ImportError("Suspicious archive compression ratio.");
                long size=0;CRC32 crc=new CRC32();
                try(InputStream in=zip.getInputStream(e)){int n;while((n=in.read(buf))!=-1){
                    size+=n;expanded+=n;
                    if(size>MAX_ENTRY||expanded>MAX_EXPANDED||size>e.getSize())
                        throw new ImportError("EPUB expanded-size limit exceeded.");
                    crc.update(buf,0,n);
                }}
                if(size!=e.getSize()||crc.getValue()!=e.getCrc())throw new ImportError("Corrupt EPUB entry.");
            }
            // No archive path can simultaneously be a resource and a parent directory.
            // Do not rely on the navigator's interpretation of ambiguous entry trees.
            for(String name:names){
                for(int slash=name.indexOf('/');slash>=0;slash=name.indexOf('/',slash+1))
                    if(fileNames.contains(name.substring(0,slash)))throw new ImportError("EPUB file/directory path conflict.");
            }
            // EPUB requires first local header to be mimetype, stored and with no extra field.
            // Some ordinary publishers put it later or compress it; we reject rather than modify bytes.
            verifyFirstMimetype(file);
            ZipEntry mime=zip.getEntry("mimetype");
            if(mime==null||mime.getMethod()!=ZipEntry.STORED||mime.getSize()!=MIME.length()||
                !MIME.equals(new String(readSmall(zip,mime,256),StandardCharsets.US_ASCII)))
                throw new ImportError("Not a standard EPUB file.");
            ZipEntry container=zip.getEntry("META-INF/container.xml");
            if(container==null)throw new ImportError("EPUB container is missing.");
            // Content protection remains unsupported. IDPF font embedding obfuscation is
            // not content encryption (EPUB 3.3); validate it narrowly below and leave the
            // book and embedded font bytes intact for the standard reader implementation.
            if(zip.getEntry("META-INF/rights.xml")!=null||zip.getEntry("META-INF/license.lcpl")!=null)
                throw new ImportError("Protected EPUB cannot open. Choose an unprotected EPUB; no DRM is removed.");
            Document c=parseXml(readSmall(zip,container,MAX_METADATA));
            Element root=c.getDocumentElement();
            if(!named(root,CONTAINER_NS,"container"))throw new ImportError("Invalid EPUB container.");
            rejectXmlBase(c);
            List<Element> files=children(singleChild(root,CONTAINER_NS,"rootfiles"),CONTAINER_NS,"rootfile");
            if(c.getElementsByTagNameNS(CONTAINER_NS,"rootfile").getLength()!=files.size())
                throw new ImportError("Invalid EPUB rootfile placement.");
            boolean found=false;Set<String> rootPaths=new HashSet<>();
            for(Element entry:files){
                if(!"application/oebps-package+xml".equals(entry.getAttribute("media-type")))continue;
                String path=entry.getAttribute("full-path");
                if(!rootPaths.add(safeName(path)))throw new ImportError("Duplicate EPUB root package.");
                ZipEntry opf=zip.getEntry(path);
                if(opf==null||opf.isDirectory())throw new ImportError("EPUB package is missing.");
                Document p=parseXml(readSmall(zip,opf,MAX_METADATA));
                Element pkg=p.getDocumentElement();
                if(!named(pkg,OPF_NS,"package"))throw new ImportError("Invalid EPUB package.");
                rejectXmlBase(p);
                Element manifest=singleChild(pkg,OPF_NS,"manifest"),spine=singleChild(pkg,OPF_NS,"spine");
                List<Element> items=children(manifest,OPF_NS,"item");
                List<Element> spineItems=children(spine,OPF_NS,"itemref");
                if(items.isEmpty()||spineItems.isEmpty()||
                    p.getElementsByTagNameNS(OPF_NS,"manifest").getLength()!=1||
                    p.getElementsByTagNameNS(OPF_NS,"spine").getLength()!=1||
                    p.getElementsByTagNameNS(OPF_NS,"item").getLength()!=items.size()||
                    p.getElementsByTagNameNS(OPF_NS,"itemref").getLength()!=spineItems.size())
                    throw new ImportError("Invalid EPUB manifest or spine placement.");
                Map<String,String> fallbackById=new HashMap<>();
                for(Element item:items){
                    String id=item.getAttribute("id");
                    if(id.isBlank()||!id.equals(id.strip())||fallbackById.putIfAbsent(id,item.getAttribute("fallback"))!=null)
                        throw new ImportError("Missing or duplicate EPUB manifest ID.");
                    List<String> props=Arrays.asList(item.getAttribute("properties").split("\\s+"));
                    if(props.contains("scripted")||props.contains("remote-resources"))
                        throw new ImportError("This EPUB needs active scripts or remote resources; only passive offline EPUBs are supported.");
                    String media=mediaBase(item.getAttribute("media-type"));
                    String resource=resolveLocal(path,item.getAttribute("href"));
                    if(zip.getEntry(resource)==null||zip.getEntry(resource).isDirectory())
                        throw new ImportError("Declared EPUB resource is missing.");
                    if(media.equals("text/css"))styles.add(resource);
                    if(media.contains("javascript")||media.contains("ecmascript")||media.equals("application/wasm"))
                        throw new ImportError("This EPUB needs active scripts; only passive offline EPUBs are supported.");
                    if(media.equals("application/xhtml+xml")||media.equals("image/svg+xml")||media.equals("text/html")||media.equals("application/x-dtbncx+xml")||media.equals("application/smil+xml"))
                        markup.add(resource);
                    if(Set.of("font/otf","font/ttf","font/woff","font/woff2","application/vnd.ms-opentype",
                        "application/font-sfnt","application/font-woff","application/x-font-ttf","application/x-font-opentype").contains(media))
                        fonts.add(resource);
                }
                for(Element itemref:spineItems)
                    if(!fallbackById.containsKey(itemref.getAttribute("idref")))
                        throw new ImportError("EPUB spine references an undeclared resource.");
                validateFallbacks(fallbackById);
                found=true;
            }
            if(!found)throw new ImportError("EPUB root package missing.");
            ZipEntry encryption=zip.getEntry("META-INF/encryption.xml");
            if(encryption!=null)validateFontEmbedding(zip,encryption,fonts);
            // Avoid executing author scripts or loading embedded local actors. Accept standard
            // XHTML and SVG artwork; this is a conservative gate, not a proof of WebView sandboxing.
            for(String member:markup){
                ZipEntry entry=zip.getEntry(member);
                if(entry==null||entry.isDirectory())throw new ImportError("EPUB markup member missing.");
                validateMarkup(readSmall(zip,entry,MAX_MARKUP),member,styles);
            }
            // Check every stylesheet declared or referenced, including local imports with
            // nonstandard file extensions. The original bytes and typography are unchanged.
            ArrayDeque<String> queue=new ArrayDeque<>(styles);
            while(!queue.isEmpty()){
                String member=queue.removeFirst();
                ZipEntry entry=zip.getEntry(member);
                if(entry==null||entry.isDirectory())throw new ImportError("EPUB stylesheet is missing.");
                PassiveResources.inspectCss(PassiveResources.cssText(readSmall(zip,entry,MAX_MARKUP)),(url,imported)->{
                    String resolved=PassiveResources.reference(member,url,false,imported);
                    if(imported&&resolved!=null&&styles.add(resolved))queue.addLast(resolved);
                });
            }
        }catch(ZipException e){throw new ImportError("This file is not a readable EPUB archive. Download an unprotected EPUB copy.");}
    }
    private static boolean named(Element element,String namespace,String name){
        return namespace.equals(element.getNamespaceURI())&&name.equals(element.getLocalName());
    }
    private static List<Element> children(Element parent,String namespace,String name){
        List<Element> matches=new ArrayList<>();
        for(Node child=parent.getFirstChild();child!=null;child=child.getNextSibling())
            if(child instanceof Element e&&named(e,namespace,name))matches.add(e);
        return matches;
    }
    private static Element singleChild(Element parent,String namespace,String name)throws ImportError{
        List<Element> matches=children(parent,namespace,name);
        if(matches.size()!=1)throw new ImportError("Missing or ambiguous EPUB "+name+".");
        return matches.get(0);
    }
    /** EPUB package/container paths have a single archive base. Do not allow a second base
     * interpretation to invalidate the resource checks before Readium sees those bytes. */
    private static void rejectXmlBase(Document document)throws ImportError{
        NodeList all=document.getElementsByTagName("*");
        for(int i=0;i<all.getLength();i++)
            if(((Element)all.item(i)).hasAttributeNS("http://www.w3.org/XML/1998/namespace","base"))
                throw new ImportError("EPUB base address is not supported.");
    }
    /** Resource type checks must still apply to a publisher's MIME parameter or extra whitespace.
     * Nonstandard filename extensions are valid for manifest resources; cannot use suffix alone. */
    private static String mediaBase(String value)throws ImportError{
        int semicolon=value.indexOf(';');
        String base=(semicolon<0?value:value.substring(0,semicolon)).strip().toLowerCase(Locale.ROOT);
        if(!base.matches("[a-z0-9!#$%&'*+.^_`|~-]+/[a-z0-9!#$%&'*+.^_`|~-]+"))
            throw new ImportError("Invalid EPUB resource media type.");
        return base;
    }
    /** Check manifest fallback chains iteratively, so publisher mistakes cannot send the
     * parser into an unresolved or cyclic fallback. Linear time across manifest IDs. */
    private static void validateFallbacks(Map<String,String> edges)throws ImportError{
        Set<String> complete=new HashSet<>();
        for(String start:edges.keySet()){
            if(complete.contains(start))continue;
            Set<String> chain=new HashSet<>();String next=start;
            while(!next.isEmpty()&&!complete.contains(next)){
                if(!edges.containsKey(next)||!chain.add(next))
                    throw new ImportError("EPUB manifest fallback is missing or cyclic.");
                next=edges.get(next);
            }
            complete.addAll(chain);
        }
    }
    private static void validateFontEmbedding(ZipFile zip,ZipEntry entry,Set<String> declaredFonts)throws IOException{
        String ns="http://www.w3.org/2001/04/xmlenc#";
        Document d=parseXml(readSmall(zip,entry,MAX_METADATA));
        if(!named(d.getDocumentElement(),CONTAINER_NS,"encryption"))
            throw new ImportError("Unsupported EPUB protection metadata.");
        rejectXmlBase(d);
        NodeList data=d.getElementsByTagNameNS(ns,"EncryptedData");
        if(data.getLength()==0)throw new ImportError("Unsupported EPUB protection metadata.");
        Set<String> targets=new HashSet<>();
        for(int i=0;i<data.getLength();i++){
            Element el=(Element)data.item(i);
            NodeList methods=el.getElementsByTagNameNS(ns,"EncryptionMethod");
            NodeList refs=el.getElementsByTagNameNS(ns,"CipherReference");
            if(methods.getLength()!=1||refs.getLength()!=1||
               el.getElementsByTagNameNS(ns,"CipherValue").getLength()!=0||
               !"http://www.idpf.org/2008/embedding".equals(((Element)methods.item(0)).getAttribute("Algorithm")))
                throw new ImportError("Encrypted EPUB content is not supported.");
            String path=resolveLocal("container.xml",((Element)refs.item(0)).getAttribute("URI"));
            String lower=path.toLowerCase(Locale.ROOT);
            if(!declaredFonts.contains(path)||zip.getEntry(path)==null||zip.getEntry(path).isDirectory()||
               !(lower.endsWith(".otf")||lower.endsWith(".ttf")||lower.endsWith(".woff")||lower.endsWith(".woff2"))||
               !targets.add(path))
               throw new ImportError("Obfuscation outside a declared embedded font is not supported.");
        }
    }
    private static String resolveLocal(String packagePath,String href)throws ImportError{
        try{
            java.net.URI uri=new java.net.URI(href);
            if(uri.isAbsolute()||uri.getRawAuthority()!=null||uri.getRawQuery()!=null||uri.getRawFragment()!=null||uri.getPath()==null||uri.getPath().isBlank())
                throw new ImportError("Nonlocal or invalid markup resource.");
            Path parent=Path.of(packagePath).getParent();
            Path full=(parent==null?Path.of(""):parent).resolve(uri.getPath()).normalize();
            if(full.isAbsolute()||full.startsWith(".."))throw new ImportError("Unsafe markup reference.");
            String path=full.toString().replace(File.separatorChar,'/');
            safeName(path);return path;
        }catch(ImportError e){throw e;}catch(Exception e){throw new ImportError("Invalid EPUB markup reference.");}
    }
    private static void checkProcessingInstructions(Node node)throws ImportError{
        for(Node child=node.getFirstChild();child!=null;child=child.getNextSibling()){
            if(child.getNodeType()==Node.PROCESSING_INSTRUCTION_NODE&&"xml-stylesheet".equalsIgnoreCase(child.getNodeName()))
                throw new ImportError("External XML stylesheet instructions are not supported.");
        }
    }
    private static void cssInMarkup(String text,String member,Set<String> styles)throws ImportError{
        PassiveResources.inspectCss(text,(url,imported)->{
            String resolved=PassiveResources.reference(member,url,false,imported);
            if(imported&&resolved!=null)styles.add(resolved);
        });
    }
    private static void validateMarkup(byte[] data,String member,Set<String> styles)throws ImportError{
        Document d=parseXml(data,true);checkProcessingInstructions(d);
        if(d.getDoctype()!=null&&d.getDoctype().getSystemId()!=null){
            String id=d.getDoctype().getSystemId();
            boolean legacyNcx="ncx".equals(d.getDocumentElement().getLocalName())&&
                "http://www.daisy.org/z3986/2005/ncx/".equals(d.getDocumentElement().getNamespaceURI())&&
                Set.of("http://www.daisy.org/z3986/2005/ncx-2005-1.dtd","https://www.daisy.org/z3986/2005/ncx-2005-1.dtd").contains(id);
            boolean legacyW3c=Set.of("http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd","https://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd",
                "http://www.w3.org/TR/xhtml1/DTD/xhtml1-strict.dtd","https://www.w3.org/TR/xhtml1/DTD/xhtml1-strict.dtd",
                "http://www.w3.org/TR/xhtml1/DTD/xhtml1-transitional.dtd","https://www.w3.org/TR/xhtml1/DTD/xhtml1-transitional.dtd",
                "http://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd","https://www.w3.org/Graphics/SVG/1.1/DTD/svg11.dtd").contains(id);
            if(!legacyNcx&&!legacyW3c)throw new ImportError("Unsupported external XML type declaration.");
        }
        NodeList elements=d.getElementsByTagName("*");
        Set<String> blocked=Set.of("script","iframe","object","embed","applet","foreignobject","form","base",
            "set","animate","animatemotion","animatetransform","animatecolor","discard");
        Set<String> resourceAttrs=Set.of("href","src","data","action","poster","background","longdesc","manifest","profile","codebase","archive");
        Set<String> svgCss=Set.of("fill","stroke","filter","clip-path","mask","marker","marker-start","marker-mid","marker-end","cursor");
        for(int i=0;i<elements.getLength();i++){
            Element e=(Element)elements.item(i);checkProcessingInstructions(e);
            String name=(e.getLocalName()==null?e.getTagName():e.getLocalName()).toLowerCase(Locale.ROOT);
            boolean externalReference=name.equals("a")||name.equals("area");
            boolean stylesheet=name.equals("link")&&Arrays.asList(e.getAttribute("rel").toLowerCase(Locale.ROOT).split("\\s+")).contains("stylesheet");
            if((blocked.contains(name)&&!(name.equals("set")&&"http://www.w3.org/1998/Math/MathML".equals(e.getNamespaceURI())))||"http://www.w3.org/2001/XInclude".equals(e.getNamespaceURI())||
                ("meta".equals(name)&&"refresh".equalsIgnoreCase(e.getAttribute("http-equiv").strip())))
                throw new ImportError("Active EPUB markup is not supported.");
            if(name.equals("style"))cssInMarkup(e.getTextContent(),member,styles);
            NamedNodeMap attrs=e.getAttributes();
            for(int j=0;j<attrs.getLength();j++){
                Node a=attrs.item(j);
                String k=(a.getLocalName()==null?a.getNodeName():a.getLocalName()).toLowerCase(Locale.ROOT);
                String value=a.getNodeValue();
                if(k.startsWith("on")||Set.of("srcdoc","ping","autoplay","download").contains(k)||
                    (k.equals("base")&&"http://www.w3.org/XML/1998/namespace".equals(a.getNamespaceURI())))
                    throw new ImportError("Active EPUB handler, tracking, or base address is not supported.");
                if(resourceAttrs.contains(k)){
                    boolean link=externalReference&&k.equals("href");
                    boolean sheet=stylesheet&&k.equals("href");
                    String path=PassiveResources.reference(member,value,link,sheet);
                    if(sheet&&path!=null)styles.add(path);
                }else if(k.equals("srcset")||k.equals("imagesrcset")){
                    if(value.toLowerCase(Locale.ROOT).contains("data:"))throw new ImportError("Embedded srcset is not supported.");
                    for(String candidate:value.split(",")){
                        String[] fields=candidate.strip().split("\\s+");
                        if(fields.length==0||fields[0].isEmpty()||fields.length>2||
                           (fields.length==2&&!fields[1].matches("[0-9]+w|[0-9]+(?:\\.[0-9]+)?x")))
                            throw new ImportError("Unsupported EPUB image candidate.");
                        PassiveResources.reference(member,fields[0],false,false);
                    }
                }else if(k.equals("style")||svgCss.contains(k))cssInMarkup(value,member,styles);
            }
        }
    }
    private static void verifyFirstMimetype(Path file)throws IOException{
        try(InputStream in=Files.newInputStream(file)){
            byte[] h=in.readNBytes(30);
            byte[] expected=MIME.getBytes(StandardCharsets.US_ASCII);
            if(h.length!=30 || h[0]!=0x50||h[1]!=0x4b||h[2]!=3||h[3]!=4 ||
               (le16(h,6)&0x2041)!=0||le16(h,8)!=0||le16(h,26)!=8||le16(h,28)!=0||
               !Arrays.equals(in.readNBytes(8),"mimetype".getBytes(StandardCharsets.US_ASCII))||
               !Arrays.equals(in.readNBytes(expected.length),expected))
                throw new ImportError("Not a standard EPUB mimetype header.");
            // The first local ZIP header is checked independently of the central directory.
            // A data-descriptor flag permits unset local sizes/CRC; otherwise these must match.
            CRC32 crc=new CRC32();crc.update(expected);
            if((le16(h,6)&8)==0&&(le32(h,14)!=crc.getValue()||
               le32(h,18)!=expected.length||le32(h,22)!=expected.length))
                throw new ImportError("Invalid local EPUB mimetype metadata.");
        }
    }
    private static int le16(byte[] h,int i){return (h[i]&255)|((h[i+1]&255)<<8);}
    private static long le32(byte[] h,int i){return Integer.toUnsignedLong(le16(h,i)|(le16(h,i+2)<<16));}
    private static byte[] readSmall(ZipFile z,ZipEntry e,long max)throws IOException{
        if(e.getSize()>max)throw new ImportError("EPUB metadata too large.");
        try(InputStream in=z.getInputStream(e)){
            byte[] b=in.readNBytes((int)max+1);
            if(b.length>max||b.length!=e.getSize())throw new ImportError("Invalid EPUB metadata size.");
            return b;
        }
    }
    private static Document parseXml(byte[] b)throws ImportError{return parseXml(b,false);}
    private static Document parseXml(byte[] b,boolean markup)throws ImportError{
        // EPUB XML metadata uses UTF-8 or UTF-16. Reject DTD/entity definitions before parsing
        // (including UTF-16 NUL interleaving), and forbid any external resolver as defense in depth.
        String raw=new String(b,StandardCharsets.ISO_8859_1).replace("\u0000","").toUpperCase(Locale.ROOT);
        if(raw.contains("<!ENTITY")||(!markup&&raw.contains("<!DOCTYPE"))||
           (raw.contains("<!DOCTYPE")&&raw.substring(raw.indexOf("<!DOCTYPE")).split(">",2)[0].contains("[")))
            throw new ImportError("Unsafe EPUB XML declaration.");
        try{
            DocumentBuilderFactory f=DocumentBuilderFactory.newInstance();f.setNamespaceAware(true);
            f.setExpandEntityReferences(false);
            try{f.setXIncludeAware(false);}catch(UnsupportedOperationException ignored){}
            for(String feat:List.of("http://apache.org/xml/features/disallow-doctype-decl",
                "http://xml.org/sax/features/external-general-entities","http://xml.org/sax/features/external-parameter-entities")){
                try{f.setFeature(feat,!markup&&feat.endsWith("disallow-doctype-decl"));}catch(Exception ignored){}
            }
            var builder=f.newDocumentBuilder();
            builder.setEntityResolver((a,c)->{if(markup)return new InputSource(new StringReader(""));throw new SAXException("External entity forbidden");});
            Document d=builder.parse(new ByteArrayInputStream(b));
            if(d.getDoctype()!=null&&(!markup||d.getDoctype().getInternalSubset()!=null))throw new ImportError("Unsafe EPUB XML declaration.");
            return d;
        }catch(ImportError e){throw e;}
        catch(Exception e){throw new ImportError("Invalid or unsafe EPUB metadata XML.");}
    }
}
