import java.io.*;
import java.nio.file.*;
import java.util.*;

public final class PositionJournalTest {
    static int passed;
    static void check(boolean ok,String description){if(!ok)throw new AssertionError(description);passed++;}
    interface Trial{void run()throws Exception;}
    static void reject(Trial trial,String description)throws Exception{
        try{trial.run();throw new AssertionError(description);}catch(IOException expected){passed++;}
    }
    static Continuity.Anchor a(String href,String id,int offset){return new Continuity.Anchor("sha256-book",href,id,offset);}
    public static void main(String[]args)throws Exception{
        Path root=Files.createTempDirectory("quiet-read-journal-");
        try{
            var j=new PositionJournal(root,"sha256-book");
            check(j.load().status()==PositionJournal.Status.NEW,"fresh book");
            var s=Continuity.mark(Continuity.start(a("c1.xhtml","repeated-1",0)),"a","Inicio — niño");
            check(j.save(s)==1,"first commit");
            s=Continuity.play(Continuity.mode(s,Continuity.Mode.IMMERSIVE));
            s=Continuity.audiblePosition(s,s.generation(),1,a("c1.xhtml","repeated-2",7));
            s=Continuity.mark(s,"b","Walk 🎧");
            check(j.save(s)==2,"second commit");
            var l=new PositionJournal(root,"sha256-book").load();
            check(l.sequence()==2&&l.status()==PositionJournal.Status.OK,"restore latest");
            check(l.state().cursor().equals(s.cursor()),"heard anchor and exact repeated sentence");
            check(!l.state().playing()&&l.state().followText()&&l.state().mode()==s.mode(),"paused immersive restore");
            check(l.state().generation()>s.generation(),"new playback callback generation");
            check(l.state().bookmarks().equals(s.bookmarks()),"multiple unicode bookmarks preserved");
            Files.writeString(root.resolve("position-interrupted.tmp"),"partial");
            check(j.load().sequence()==2,"orphan temp ignored");
            var next=Continuity.visiblePosition(Continuity.mode(s,Continuity.Mode.READ),a("c2.xhtml","repeated-1",0),true);
            check(j.save(next)==3,"overwriting older slot");
            check(j.load().state().cursor().equals(next.cursor()),"chapter boundary durable");
            reject(()->new PositionJournal(root,"different-edition").load(),"no guessed edition mapping");
            reject(()->new PositionJournal(root,"different-edition").save(next),"wrong-edition save rejected");
            byte[] valid=Files.readAllBytes(root.resolve("position-1.bin"));
            byte[] broken=valid.clone();broken[20]^=1;Files.write(root.resolve("position-1.bin"),broken);
            var recovered=j.load();
            check(recovered.status()==PositionJournal.Status.RECOVERED&&recovered.sequence()==2,"latest damaged, explicit fallback");
            check(recovered.state().cursor().equals(s.cursor())&&recovered.state().bookmarks().equals(s.bookmarks()),"last good position still intact");
            reject(()->j.save(next),"no silent overwrite following recovery");
            check(Arrays.equals(broken,Files.readAllBytes(root.resolve("position-1.bin"))),"damaged evidence retained");
            reject(()->j.confirmRecovery(3),"stale recovery confirmation rejected");
            Path archive=j.confirmRecovery(2);
            check(Arrays.equals(broken,Files.readAllBytes(archive)),"damaged record archived after explicit recovery");
            check(j.load().status()==PositionJournal.Status.OK && j.load().sequence()==2,"confirmation makes healthy snapshot current");
            check(j.save(next)==3,"normal save after explicit confirmation");
            Files.write(root.resolve("position-1.bin"),new byte[]{2});
            Files.write(root.resolve("position-0.bin"),new byte[]{1});
            reject(()->j.load(),"both snapshots damaged, no silent reset");
            reject(()->j.save(next),"both damaged, no overwrite");
            System.out.println(passed+" persistence assertions passed (host Java, not Android I/O).");
        }finally{
            try(var paths=Files.walk(root)){for(var path:paths.sorted(Comparator.reverseOrder()).toList())Files.deleteIfExists(path);}
        }
    }
}
