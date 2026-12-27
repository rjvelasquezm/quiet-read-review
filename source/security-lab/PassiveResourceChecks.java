package com.quietpixel.readiumlab;
import java.io.*;
import java.nio.file.*;
import java.util.*;
/** Synthetic inert references only; no network, Android or private file access. */
public final class PassiveResourceChecks {
    static int count;
    static Map<String,byte[]> book(String body,String head){
        String x="<html xmlns='http://www.w3.org/1999/xhtml'><head><title>Test</title>"+head+"</head><body><p>Sample</p>"+body+"</body></html>";
        return EpubArchiveTest.normal(x);
    }
    static void reject(Path root,Map<String,byte[]> m,String label)throws IOException{
        EpubArchiveTest.reject(root,m,label);count++;
    }
    static void allow(Path root,Map<String,byte[]> m,String label)throws IOException{
        byte[] bytes=EpubArchiveTest.archive(m);
        try(var stage=EpubArchiveTest.stage(root,bytes)){if(!Arrays.equals(bytes,Files.readAllBytes(stage.file())))throw new AssertionError(label);}
        count++;
    }
    static Map<String,byte[]> css(String value){
        var m=book("<img src='art.png'/>","<link rel='stylesheet' href='book.css'/>");
        m.put("OEBPS/book.css",EpubArchiveTest.b(value));m.put("OEBPS/art.png",new byte[]{1,2,3});
        m.put("OEBPS/content.opf",EpubArchiveTest.b(EpubArchiveTest.opf("").replace("</manifest>",
            "<item id='css' href='book.css' media-type='text/css'/><item id='img' href='art.png' media-type='image/png'/></manifest>")));
        return m;
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("quiet-passive-tests-");
        try{
            if(args.length>0&&args[0].equals("baseline")){
                int accepted=0;
                for(var m:List.of(book("<img src='https://example.invalid/image.png'/>",""),
                    css("p{background:url(file:///quiet-test-missing.png)}"),
                    book("<img srcset='file:///quiet-test-missing.png 1x'/>",""))){
                    try(var s=EpubArchiveTest.stage(root,EpubArchiveTest.archive(m))){accepted++;}catch(EpubArchive.ImportError ignored){}
                }
                System.out.println("Baseline passive-reference gaps accepted: "+accepted+"/3 (no fetch attempted).");
                return;
            }
            allow(root,book("<a href='https://example.invalid/reference'>Reference</a><a href='#note'>Note</a>",""),"inert external link");
            allow(root,css("p{color:navy;background:url('art.png')} @font-face {font-family:local;src:local('Arial')}"),"local CSS");
            allow(root,css("p{color:navy;background:url(art.png)} /* benign comment */"),"unquoted local CSS");
            allow(root,css("p{background:u\\72l(art.png)}"),"escaped local URL token");
            allow(root,css("@namespace html url(http://www.w3.org/1999/xhtml); html|p{color:navy}"),"inert namespace URI");
            allow(root,css("p::after{content:'https://example.invalid/ is just quoted text'}"),"inert CSS string");
            reject(root,css("@import '';"),"empty stylesheet ref");
            reject(root,css("p{background:url(art.png)}\u0000"),"NUL in stylesheet");
            var m=css("@import 'more.css'; p{background:url(art.png)}");m.put("OEBPS/more.css",EpubArchiveTest.b("p{margin:1em}"));allow(root,m,"local CSS import");
            reject(root,book("<img src='https://example.invalid/image.png'/>",""),"remote image");
            reject(root,book("<img src='//example.invalid/image.png'/>",""),"protocol-relative image");
            reject(root,book("<img src='file:///quiet-test-missing.png'/>",""),"file image");
            reject(root,book("<img srcset='file:///quiet-test-missing.png 1x'/>",""),"file srcset");
            reject(root,book("<video poster='content://example.invalid/image'/>",""),"content poster");
            reject(root,book("<audio autoplay='autoplay'/>",""),"autoplay");
            reject(root,book("<a href='https://example.invalid/' ping='https://example.invalid/ping'>Reference</a>",""),"link ping");
            reject(root,book("<img xml:base='https://example.invalid/' src='art.png'/>",""),"xml base");
            reject(root,book("<svg xmlns='http://www.w3.org/2000/svg'><set attributeName='href' to='file:///quiet-test-missing'/></svg>",""),"active SVG mutation");
            reject(root,book("<img src='data:image/svg+xml;base64,PHN2Zy8+'/>",""),"SVG data URI");
            reject(root,book("<img src='../../outside.png'/>",""),"resource escapes archive");
            reject(root,css("p{background:url(file:///quiet-test-missing.png)}"),"local file CSS");
            reject(root,css("p{background:u\\72l(f\\69le:///quiet-test-missing.png)}"),"escaped CSS file scheme");
            reject(root,css("@import \"https://example.invalid/remote.css\";"),"remote CSS import");
            m=css("@import 'hidden.txt';");m.put("OEBPS/hidden.txt",EpubArchiveTest.b("p{background:url(content://example.invalid/secret)}"));reject(root,m,"nonstandard imported stylesheet");
            reject(root,css("p{background-image:image-set(\"https://example.invalid/image.png\" 1x)}"),"unsupported alternate resource syntax");
            reject(root,book("<p style='background-image:url(content://example.invalid/image)'>Styled</p>",""),"inline CSS");
            reject(root,book("<p>Styled</p>","<style>p{background:url(https://example.invalid/image.png)}</style>"),"embedded style");
            m=book("","");m.put("OEBPS/content.opf",EpubArchiveTest.b(EpubArchiveTest.opf("").replace("</manifest>","<item id='remote' href='https://example.invalid/image.png' media-type='image/png'/></manifest>")));reject(root,m,"undeclared remote manifest resource");
            m=book("","");m.put("OEBPS/chapter.xhtml",EpubArchiveTest.b("<?xml-stylesheet href='file:///quiet-test-missing.css' type='text/css'?>"+new String(m.get("OEBPS/chapter.xhtml"),java.nio.charset.StandardCharsets.UTF_8)));reject(root,m,"XML stylesheet instruction");
            allow(root,book("<img src='data:image/png;base64,AQID'/>",""),"embedded raster resource");
            allow(root,css("@font-face{font-family:Demo;src:url(data:font/woff2;base64,AQID)}"),"embedded font resource");
            allow(root,book("<img srcset='art.png 1x, art2.png 2x'/>",""),"local image candidates");
            allow(root,book("<math xmlns='http://www.w3.org/1998/Math/MathML'><set><ci>x</ci></set></math>",""),"ordinary MathML set");
            reject(root,book("<svg xmlns='http://www.w3.org/2000/svg'><rect fill='url(file:///quiet-test-missing)'/></svg>",""),"SVG passive resource");
            m=book("","");m.put("OEBPS/toc.ncx",EpubArchiveTest.b("<!DOCTYPE ncx PUBLIC '-//NISO//DTD ncx 2005-1//EN' 'http://www.daisy.org/z3986/2005/ncx-2005-1.dtd'><ncx xmlns='http://www.daisy.org/z3986/2005/ncx/'><navMap><navPoint><content src='chapter.xhtml'/></navPoint></navMap></ncx>"));allow(root,m,"legacy standard NCX declaration, no external resolution");
            m=book("","");m.put("OEBPS/toc.ncx",EpubArchiveTest.b("<ncx xmlns='http://www.daisy.org/z3986/2005/ncx/'><navMap><navPoint><content src='file:///quiet-test-missing'/></navPoint></navMap></ncx>"));reject(root,m,"NCX external target");
            m=book("","");m.put("OEBPS/overlay.smil",EpubArchiveTest.b("<smil xmlns='http://www.w3.org/ns/SMIL'><body><par><audio src='https://example.invalid/audio'/></par></body></smil>"));reject(root,m,"SMIL remote resource");
            allow(root,book("<a href='mailto:test@example.invalid'>Author</a>",""),"inert mail reference");
            System.out.println(count+" passive-resource policy cases passed; no fetch or renderer invoked.");
        }finally{EpubArchiveTest.cleanup(root);}
    }
}
