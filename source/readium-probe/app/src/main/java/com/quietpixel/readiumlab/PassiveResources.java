package com.quietpixel.readiumlab;

import java.net.URI;
import java.nio.*;
import java.nio.charset.*;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

/** Conservative passive-reference gate for offline EPUBs. It does not render or fetch data.
 * CSS lexical checks recognize URL/import tokens, including escaped identifiers and strings.
 * This is defense-in-depth, not a replacement for actual WebView isolation. */
final class PassiveResources {
    private static EpubArchive.ImportError fail(String detail){return new EpubArchive.ImportError(detail);}
    private static final Pattern RASTER_OR_FONT=Pattern.compile(
        "data:(?:image/(?:png|jpeg|gif|webp|avif)|font/(?:woff2?|ttf|otf)|application/font-woff);base64,[a-zA-Z0-9+/]+={0,2}",Pattern.CASE_INSENSITIVE);
    /** Returns the normalized in-container path or null for an inert reference/fragment/embedded raster/font. */
    static String reference(String member,String input,boolean hyperlink,boolean stylesheet)throws EpubArchive.ImportError{
        String value=input.strip();
        if(value.isEmpty()){if(stylesheet)throw fail("Empty stylesheet reference.");return null;}
        if(value.codePoints().anyMatch(cp->cp<32||cp==127)||value.indexOf('\\')>=0)
            throw fail("Unsafe control or separator in EPUB resource.");
        if(value.regionMatches(true,0,"data:",0,5)){
            if(hyperlink||stylesheet||!RASTER_OR_FONT.matcher(value).matches())throw fail("Unsupported embedded resource.");
            return null;
        }
        try{
            URI uri=new URI(value.replace(" ","%20"));
            if(uri.isAbsolute()){
                String scheme=uri.getScheme().toLowerCase(Locale.ROOT);
                if(hyperlink&&!stylesheet&&Set.of("http","https","mailto","tel").contains(scheme))return null;
                throw fail("Nonlocal EPUB resource is not supported offline.");
            }
            if(uri.getRawAuthority()!=null||value.startsWith("//"))throw fail("Remote EPUB resource is not supported offline.");
            String path=uri.getPath();
            if(path==null||path.isEmpty()){
                if(stylesheet)throw fail("Stylesheet must be an archive member.");
                return null; // a fragment or same-document reference
            }
            if(path.startsWith("/")||path.indexOf('\\')>=0||path.indexOf(':')>=0||
                path.codePoints().anyMatch(cp->cp<32||cp==127))throw fail("Unsafe EPUB resource path.");
            Path parent=Path.of(member).getParent();
            Path resolved=(parent==null?Path.of(""):parent).resolve(path).normalize();
            if(resolved.isAbsolute()||resolved.startsWith("..")||resolved.toString().isBlank())
                throw fail("EPUB resource escapes its archive.");
            return resolved.toString().replace(java.io.File.separatorChar,'/');
        }catch(EpubArchive.ImportError e){throw e;}catch(Exception e){throw fail("Invalid EPUB resource URL.");}
    }
    static String cssText(byte[] bytes)throws EpubArchive.ImportError{
        Charset charset=StandardCharsets.UTF_8;int start=0;
        if(bytes.length>=3&&(bytes[0]&255)==0xef&&(bytes[1]&255)==0xbb&&(bytes[2]&255)==0xbf)start=3;
        else if(bytes.length>=2&&(bytes[0]&255)==0xfe&&(bytes[1]&255)==0xff){charset=StandardCharsets.UTF_16BE;start=2;}
        else if(bytes.length>=2&&(bytes[0]&255)==0xff&&(bytes[1]&255)==0xfe){charset=StandardCharsets.UTF_16LE;start=2;}
        try{return charset.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes,start,bytes.length-start)).toString();}
        catch(CharacterCodingException e){throw fail("Unsupported stylesheet encoding.");}
    }
    @FunctionalInterface interface UrlCheck {void check(String url,boolean imported)throws EpubArchive.ImportError;}
    static void inspectCss(String css,UrlCheck urls)throws EpubArchive.ImportError{
        if(css.length()>8*1024*1024||css.indexOf(0)>=0)throw fail("Oversized or unsupported stylesheet text.");
        new Css(css,urls).scan();
    }
    private static final class Css {
        final String source;final UrlCheck urls;int index;
        Css(String source,UrlCheck urls){this.source=source;this.urls=urls;}
        boolean more(){return index<source.length();}
        char peek(){return more()?source.charAt(index):'\u0000';}
        boolean take(char c){if(more()&&peek()==c){index++;return true;}return false;}
        boolean ahead(String s){return source.startsWith(s,index);}
        static boolean name(char c){return (c>='A'&&c<='Z')||(c>='a'&&c<='z')||(c>='0'&&c<='9')||c=='_'||c=='-'||c>=128||c=='\\';}
        static boolean space(char c){return c==' '||c=='\n'||c=='\r'||c=='\t'||c=='\f';}
        static int hex(char c){return c>='0'&&c<='9'?c-'0':c>='a'&&c<='f'?c-'a'+10:c>='A'&&c<='F'?c-'A'+10:-1;}
        void skip()throws EpubArchive.ImportError{
            while(more()){
                if(space(peek()))index++;
                else if(ahead("/*")){int end=source.indexOf("*/",index+2);if(end<0)throw fail("Unfinished CSS comment.");index=end+2;}
                else break;
            }
        }
        void escape(StringBuilder out)throws EpubArchive.ImportError{
            if(!more())throw fail("Incomplete CSS escape.");
            char c=peek();
            if(c=='\r'||c=='\n'||c=='\f'){index++;if(c=='\r')take('\n');return;}
            int v=hex(c);
            if(v>=0){
                int cp=0,count=0;
                while(more()&&count<6&&hex(peek())>=0){cp=(cp<<4)|hex(peek());index++;count++;}
                if(more()&&space(peek())){char ws=peek();index++;if(ws=='\r')take('\n');}
                if(cp==0||cp>Character.MAX_CODE_POINT||cp>=0xd800&&cp<=0xdfff)throw fail("Invalid CSS escape.");
                out.appendCodePoint(cp);
            }else{out.append(c);index++;}
        }
        String identifier()throws EpubArchive.ImportError{
            StringBuilder out=new StringBuilder();
            while(more()&&name(peek())){
                if(take('\\'))escape(out);else out.append(source.charAt(index++));
            }
            return out.toString().toLowerCase(Locale.ROOT);
        }
        String string()throws EpubArchive.ImportError{
            char quote=source.charAt(index++);StringBuilder out=new StringBuilder();
            while(more()){
                char c=source.charAt(index++);
                if(c==quote)return out.toString();
                if(c=='\\')escape(out);
                else if(c=='\n'||c=='\r'||c=='\f'||c==0)throw fail("Invalid CSS string.");
                else out.append(c);
            }
            throw fail("Unfinished CSS string.");
        }
        String url()throws EpubArchive.ImportError{
            skip();
            if(!take('('))throw fail("Invalid URL function.");
            skip();String value;
            if(peek()=='\''||peek()=='"')value=string();
            else{
                StringBuilder out=new StringBuilder();
                while(more()&&peek()!=')'){
                    char c=source.charAt(index++);
                    if(c=='\\')escape(out);
                    else if(c=='\''||c=='"'||c=='('||c==0)throw fail("Invalid CSS URL.");
                    else out.append(c);
                }
                value=out.toString().strip();
            }
            skip();if(!take(')'))throw fail("Unfinished CSS URL.");
            return value;
        }
        String importValue()throws EpubArchive.ImportError{
            skip();if(peek()=='\''||peek()=='"')return string();
            String name=identifier();if(!name.equals("url"))throw fail("Invalid CSS import.");
            return url();
        }
        void namespace()throws EpubArchive.ImportError{
            // CSS @namespace URI is a namespace name, not a fetch. Permit ordinary declarations.
            skip();if(name(peek())&&peek()!=0){
                int start=index;String n=identifier();skip();
                if(n.equals("url")&&peek()=='('){index=start;identifier();namespaceValue(url());}
                else namespaceValue(importValue());
            }else namespaceValue(importValue());
            skip();if(!take(';')&&more())throw fail("Invalid CSS namespace declaration.");
        }
        void namespaceValue(String v)throws EpubArchive.ImportError{
            if(v.isEmpty())return;
            try{
                URI u=new URI(v);
                if(!u.isAbsolute()||!Set.of("http","https","urn").contains(u.getScheme().toLowerCase(Locale.ROOT)))
                    throw fail("Unsupported CSS namespace.");
            }catch(EpubArchive.ImportError e){throw e;}catch(Exception e){throw fail("Invalid CSS namespace.");}
        }
        void scan()throws EpubArchive.ImportError{
            while(more()){
                skip();if(!more())break;
                char c=peek();
                if(c=='\''||c=='"'){string();continue;}
                if(take('@')){
                    String id=identifier();
                    if(id.equals("import"))urls.check(importValue(),true);
                    else if(id.equals("namespace"))namespace();
                    else if(id.equals("charset")){
                        skip();if(peek()!='\''&&peek()!='"')throw fail("Invalid CSS charset.");
                        String cs=string().toLowerCase(Locale.ROOT);
                        if(!Set.of("utf-8","utf-16","utf-16le","utf-16be").contains(cs))throw fail("Unsupported CSS charset.");
                    }
                    continue;
                }
                if(name(c)){
                    String id=identifier();skip();
                    if(id.equals("url")&&peek()=='(')urls.check(url(),false);
                    else if(Set.of("image-set","-webkit-image-set","image","src","expression").contains(id)&&peek()=='(')
                        throw fail("Unsupported CSS resource function.");
                    else if(Set.of("behavior","-moz-binding").contains(id)&&peek()==':')
                        throw fail("Active CSS is not supported.");
                    continue;
                }
                index++;
            }
        }
    }
}
