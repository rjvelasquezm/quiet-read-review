package com.quietpixel.readiumlab;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.*;
import java.nio.charset.StandardCharsets;

public final class EpubArchiveTest{
 static int n;
 static void check(boolean v,String note){n++;if(!v)throw new AssertionError(note);}
 static byte[] b(String s){return s.getBytes(StandardCharsets.UTF_8);}
 static final String CONTAINER="<?xml version='1.0'?><container xmlns='urn:oasis:names:tc:opendocument:xmlns:container'><rootfiles><rootfile full-path='OEBPS/content.opf' media-type='application/oebps-package+xml'/></rootfiles></container>";
 static String opf(String props){return "<package xmlns='http://www.idpf.org/2007/opf' version='3.0'><metadata/><manifest><item id='chapter' href='chapter.xhtml' media-type='application/xhtml+xml' "+props+"/></manifest><spine><itemref idref='chapter'/></spine></package>";}
 static final String XHTML="<html xmlns='http://www.w3.org/1999/xhtml'><head><title>Example</title></head><body><p>Local text.</p></body></html>";
 static Map<String,byte[]> normal(String text){
  Map<String,byte[]> m=new LinkedHashMap<>();
  m.put("mimetype",b("application/epub+zip"));
  m.put("META-INF/container.xml",b(CONTAINER));
  m.put("OEBPS/content.opf",b(opf("")));
  m.put("OEBPS/chapter.xhtml",b(text));
  return m;
 }
 static byte[] archive(Map<String,byte[]> files)throws IOException{
  ByteArrayOutputStream bytes=new ByteArrayOutputStream();
  try(ZipOutputStream z=new ZipOutputStream(bytes)){
   for(var e:files.entrySet()){
    ZipEntry ze=new ZipEntry(e.getKey());
    if(e.getKey().equals("mimetype")){
     CRC32 crc=new CRC32();crc.update(e.getValue());ze.setMethod(ZipEntry.STORED);ze.setSize(e.getValue().length);ze.setCompressedSize(e.getValue().length);ze.setCrc(crc.getValue());
    }
    z.putNextEntry(ze);z.write(e.getValue());z.closeEntry();
   }
  }return bytes.toByteArray();
 }
 static EpubArchive.Stage stage(Path root,byte[] data)throws IOException{return EpubArchive.stage(new ByteArrayInputStream(data),root);}
 static void reject(Path root,Map<String,byte[]> m,String reason)throws IOException{reject(root,archive(m),reason);}
 static void reject(Path root,byte[] data,String reason)throws IOException{
  long before;try(var ls=Files.list(root)){before=ls.count();}
  try(var s=stage(root,data)){throw new AssertionError("Accepted "+reason);}
  catch(EpubArchive.ImportError expected){n++;}
  try(var ls=Files.list(root)){check(ls.count()==before,"rollback "+reason);}
 }
 static void cleanup(Path dir)throws IOException{try(var files=Files.walk(dir)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
 public static void main(String[]args)throws Exception{
  Path root=Files.createTempDirectory("quiet-import-tests");
  try{
   byte[] book=Files.readAllBytes(Path.of(args[0]));
   EpubArchive.Edition edition;
   try(var staged=stage(root,book)){
    check(EpubArchive.list(root).isEmpty(),"uncommitted edition invisible");
    check(Arrays.equals(Files.readAllBytes(staged.file()),book),"staged original bytes");
    check(staged.id().equals(EpubArchive.hash(Path.of(args[0]))),"SHA edition identity");
    edition=staged.commit("A Laboratory of Small Decisions");
   }
   check(EpubArchive.list(root).size()==1,"committed original");
   check(Arrays.equals(Files.readAllBytes(edition.file()),book),"committed original unchanged");
   try(var staged=stage(root,book)){
    check(staged.commit("Ignored duplicate title").equals(edition),"duplicate reuses original title and location");
   }
   check(EpubArchive.list(root).size()==1,"no duplicate shelf item");
   byte[] other=archive(normal(XHTML.replace("Local text.","Second book.")));
   EpubArchive.Edition otherEd;
   try(var staged=stage(root,other)){otherEd=staged.commit("A Laboratory of Small Decisions");}
   check(!otherEd.id().equals(edition.id()),"same title distinct editions");
   check(EpubArchive.list(root).size()==2,"two distinct books");
   try(var staged=stage(root,archive(normal(XHTML)))){check(Files.exists(staged.file()),"can stage then cancel");}
   try(var ls=Files.list(root)){check(ls.count()==2,"cancel removes temp only");}
   reject(root,b("This is not ZIP"),"not zip");
   var m=normal(XHTML);m.remove("mimetype");reject(root,m,"missing mimetype");
   m=normal(XHTML);m.put("mimetype",b("application/zip"));reject(root,m,"wrong MIME");
   m=normal(XHTML);m.remove("META-INF/container.xml");reject(root,m,"missing container");
   m=normal(XHTML);m.remove("OEBPS/content.opf");reject(root,m,"missing OPF");
   m=normal(XHTML);m.put("META-INF/container.xml",b("<invalid/>"));reject(root,m,"invalid container");
   m=normal(XHTML);m.put("META-INF/container.xml",b("<!DOCTYPE a [<!ENTITY x SYSTEM 'file:///private'>]><a>&x;</a>"));reject(root,m,"XXE");
   m=normal(XHTML);m.put("META-INF/encryption.xml",b("<encryption/>"));reject(root,m,"encrypted or obfuscated");
   m=normal(XHTML);m.put("META-INF/license.lcpl",b("{}"));reject(root,m,"LCP");
   String enc="<encryption xmlns='urn:oasis:names:tc:opendocument:xmlns:container' xmlns:enc='http://www.w3.org/2001/04/xmlenc#'><enc:EncryptedData><enc:EncryptionMethod Algorithm='http://www.idpf.org/2008/embedding'/><enc:CipherData><enc:CipherReference URI='OEBPS/font.otf'/></enc:CipherData></enc:EncryptedData></encryption>";
   m=normal(XHTML);
   m.put("OEBPS/content.opf",b(opf("").replace("</manifest>","<item id='font' href='font.otf' media-type='font/otf'/></manifest>")));
   m.put("OEBPS/font.otf",b("test bytes not actually a font"));
   m.put("META-INF/encryption.xml",b(enc));
   try(var staged=stage(root,archive(m))){check(true,"standard declared font obfuscation admitted; no font extraction");}
   m.put("META-INF/encryption.xml",b(enc.replace("OEBPS/font.otf","OEBPS/chapter.xhtml")));
   reject(root,m,"obfuscation aimed at text");
   m.put("META-INF/encryption.xml",b(enc.replace("http://www.idpf.org/2008/embedding","http://www.w3.org/2001/04/xmlenc#aes128-cbc")));
   reject(root,m,"actual encryption algorithm rejected");
   m.remove("OEBPS/font.otf");m.put("META-INF/encryption.xml",b(enc));reject(root,m,"obfuscated font missing");
   m=normal(XHTML);m.put("../outside.txt",b("x"));reject(root,m,"traversal");
   m=normal(XHTML);m.put("/absolute.txt",b("x"));reject(root,m,"absolute path");
   m=normal(XHTML);m.put("OEBPS\\escape.txt",b("x"));reject(root,m,"backslash");
   m=normal(XHTML);m.put("OEBPS/%2e%2e/escape.txt",b("x"));reject(root,m,"encoded traversal");
   m=normal(XHTML);m.put("OEBPS/café.txt",b("x"));m.put("OEBPS/cafe\u0301.txt",b("x"));reject(root,m,"ambiguous unicode path");
   m=normal(XHTML);m.put("OEBPS/%252e%252e/escape.txt",b("x"));reject(root,m,"double-encoded traversal");
   m=normal(XHTML);m.put("OEBPS/not-a-dir",b("x"));m.put("OEBPS/not-a-dir/child.txt",b("y"));reject(root,m,"file as archive parent");
   m=normal(XHTML);m.put("OEBPS/dir-with-payload/",b("x"));reject(root,m,"nonempty directory member");
   m=normal(XHTML);m.put("OEBPS/images/",new byte[0]);m.put("OEBPS/images/a.png",new byte[]{1});
   try(var staged=stage(root,archive(m))){check(true,"ordinary empty directory with child allowed");}
   byte[] localHeader=archive(normal(XHTML));localHeader[14]^=1;
   reject(root,localHeader,"local mimetype CRC differs from central directory");
   localHeader=archive(normal(XHTML));localHeader[18]^=1;
   reject(root,localHeader,"local mimetype compressed size differs from central directory");
   m=normal(XHTML);m.put("META-INF/container.xml",b(CONTAINER.replace("<rootfile ","<wrapper><rootfile ").replace("/></rootfiles>","/></wrapper></rootfiles>")));
   reject(root,m,"nested rootfile outside direct rootfiles");
   m=normal(XHTML);m.put("OEBPS/content.opf",b(opf("").replace("<package ","<package xml:base='https://example.invalid/' ")));reject(root,m,"package base address");
   m=normal(XHTML);m.put("OEBPS/content.opf",b(opf("").replace("</manifest>","<item id='chapter' href='other.xhtml' media-type='application/xhtml+xml'/></manifest>")));m.put("OEBPS/other.xhtml",b(XHTML));reject(root,m,"duplicate manifest ID");
   m=normal(XHTML);m.put("OEBPS/content.opf",b(opf("").replace("idref='chapter'","idref='missing'")));reject(root,m,"unresolved spine ID");
   m=normal(XHTML);m.put("OEBPS/content.opf",b(opf("fallback='missing'")));reject(root,m,"unresolved fallback ID");
   m=normal(XHTML);m.put("OEBPS/content.opf",b(opf("fallback='extra'").replace("</manifest>","<item id='extra' href='extra.bin' media-type='application/octet-stream' fallback='chapter'/></manifest>")));m.put("OEBPS/extra.bin",new byte[]{1});reject(root,m,"manifest fallback cycle");
   m=normal(XHTML);m.put("OEBPS/content.opf",b(opf("").replace("</manifest>","<item id='extra' href='extra.bin' media-type='application/octet-stream' fallback='chapter'/></manifest>")));m.put("OEBPS/extra.bin",new byte[]{1});
   try(var staged=stage(root,archive(m))){check(true,"valid fallback chain allowed");}
   m=normal(XHTML);m.put("OEBPS/content.opf",b(opf("").replace("chapter.xhtml","chapter.dat").replace("application/xhtml+xml","application/xhtml+xml; charset=utf-8")));m.remove("OEBPS/chapter.xhtml");m.put("OEBPS/chapter.dat",b(XHTML.replace("<p>","<script>1</script><p>")));reject(root,m,"parameterized XHTML nonstandard extension still scanned");
   m.put("OEBPS/chapter.dat",b(XHTML));
   try(var staged=stage(root,archive(m))){check(true,"passive nonstandard XHTML path admitted");}
   m=normal(XHTML);m.put("OEBPS/content.opf",b(opf("").replace("</manifest>","<item id='style' href='style.dat' media-type='text/css ; charset=utf-8'/></manifest>")));m.put("OEBPS/style.dat",b("p{background:url(https://example.invalid/img.png)}"));reject(root,m,"parameterized stylesheet nonstandard extension still scanned");

   m=normal(XHTML);m.put("OEBPS/content.opf",b(opf("properties='scripted'")));reject(root,m,"declared script");
   m=normal(XHTML);m.put("OEBPS/content.opf",b(opf("properties='remote-resources'")));reject(root,m,"declared remote resource");
   m=normal(XHTML);m.put("OEBPS/load.js",b("script"));reject(root,m,"script file");
   reject(root,normal(XHTML.replace("<p>","<script>1</script><p>")),"inline script");
   reject(root,normal(XHTML.replace("<p>","<p onload='x'>")),"inline event handler");
   reject(root,normal(XHTML.replace("<p>","<a href='javascript:1'>x</a><p>")),"javascript link");
   m=normal(XHTML);m.put("OEBPS/pic.svg",b("<svg xmlns='http://www.w3.org/2000/svg'><script>1</script></svg>"));reject(root,m,"active SVG");
   m=normal(XHTML);m.put("OEBPS/content.opf",b(opf("").replace("chapter.xhtml","https://example.test/x")));reject(root,m,"remote markup reference");
   m=normal(XHTML);m.put("OEBPS/content.opf",b(opf("").replace("chapter.xhtml","../../outside.xhtml")));reject(root,m,"out-of-root markup");
   m=normal(XHTML);m.put("OEBPS/bomb.bin",new byte[9*1024*1024]);reject(root,m,"oversized compression ratio");
   try(var staged=stage(root,archive(normal("<!DOCTYPE html>"+XHTML)))){check(true,"benign XHTML doctype allowed");}
   // Deliberately damage a HOST TEST copy. Duplicate import must not overwrite its original path.
   Files.write(edition.file(),b("damaged test copy"));
   try(var staged=stage(root,book)){
    try{staged.commit("Should not replace");throw new AssertionError("overwrote damaged edition");}
    catch(EpubArchive.ImportError expected){n++;}
   }
   check(Arrays.equals(Files.readAllBytes(edition.file()),b("damaged test copy")),"damaged record not overwritten");
   check(Files.exists(otherEd.file()),"other edition untouched");
   System.out.println(n+" EPUB import/admission assertions passed (host, not Android SAF/Readium runtime).");
  }finally{cleanup(root);}
 }
}
