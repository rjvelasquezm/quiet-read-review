package com.quietpixel.readiumlab;
import java.nio.file.*;
import java.util.*;
public class EditionJournalTest{
 static int n;
 static void check(boolean ok,String reason){n++;if(!ok)throw new AssertionError(reason);}
 public static void main(String[]args)throws Exception{
  Path temp=Files.createTempDirectory("quiet-edition-journal");
  try{
   String a="a".repeat(64),b="b".repeat(64);
   var ja=new PositionJournal(temp.resolve(a),a);
   var jb=new PositionJournal(temp.resolve(b),b);
   var aa=new Continuity.Anchor(a,"chapter.xhtml","same phrase",3);
   var bb=new Continuity.Anchor(b,"chapter.xhtml","same phrase",4);
   var sa=Continuity.mark(Continuity.start(aa),"one","English");
   var sb=Continuity.mark(Continuity.start(bb),"one","Español");
   ja.save(sa);jb.save(sb);
   check(ja.load().state().cursor().equals(aa),"first exact edition restores independent cursor");
   check(jb.load().state().cursor().equals(bb),"second exact edition restores independent cursor");
   check(ja.load().state().bookmarks().equals(sa.bookmarks()),"first book marks");
   check(jb.load().state().bookmarks().equals(sb.bookmarks()),"second book marks with same mark ID");
   try{ja.save(sb);throw new AssertionError("cross-edition save");}catch(java.io.IOException e){n++;}
   check(ja.load().state().cursor().equals(aa),"cross-edition rejection leaves record stable");
   var route=new EditionRoute();var ticketA=route.begin(a);var ticketB=route.begin(b);
   if(route.owns(ticketA))ja.save(Continuity.start(new Continuity.Anchor(a,"bad","late",0)));
   if(route.owns(ticketB))jb.save(Continuity.start(new Continuity.Anchor(b,"next.xhtml","new",0)));
   check(ja.load().state().cursor().equals(aa),"late old audio generation cannot change source journal");
   check(jb.load().state().cursor().spineHref().equals("next.xhtml"),"new audio generation writes only target journal");
   System.out.println(n+" multi-edition journal assertions passed (host, not Android I/O).");
  }finally{try(var files=Files.walk(temp)){for(var f:files.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(f);}}
 }
}
