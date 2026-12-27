package com.quietpixel.readiumlab;
import java.io.*;
import java.nio.file.*;
import java.util.*;
/** Test official publisher inputs without rebundling copyrighted publisher edition. */
public class ExternalBookAdmissionTest{
 public static void main(String[]args)throws Exception{
  Path root=Files.createTempDirectory("quiet-external");
  try{
   for(String arg:args){
    Path p=Path.of(arg);String title=p.getFileName().toString();
    try(InputStream in=Files.newInputStream(p);var stage=EpubArchive.stage(in,root)){
     if(!stage.id().equals(EpubArchive.hash(p))||Files.mismatch(stage.file(),p)!=-1L)throw new AssertionError();
     var e=stage.commit(title);
     if(Files.mismatch(e.file(),p)!=-1L)throw new AssertionError();
     System.out.println("ADMITTED "+title+" SHA256 "+e.id()+"; original bytes unchanged.");
    }catch(EpubArchive.ImportError e){System.out.println("NOT ADMITTED "+title+": "+e.getMessage());}
   }
   System.out.println("Stored books: "+EpubArchive.list(root).size());
  }finally{try(var files=Files.walk(root)){for(Path p:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(p);}}
 }
}
