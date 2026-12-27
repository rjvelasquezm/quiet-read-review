package com.quietpixel.readiumlab;

import java.io.*;
import java.nio.*;
import java.security.*;
import java.util.*;

public final class PortableProgressChecks {
    static int count;
    static String book="1".repeat(64),other="2".repeat(64);
    static Continuity.Anchor a(String b,String href,String text,int off){return new Continuity.Anchor(b,href,text,off);}
    static Continuity.Anchor local=a(book,"chapter.xhtml","{\"text\":\"uno\"}",0),
      exported=a(book,"chapter2.xhtml","{\"text\":\"niño 📖\"}",7);
    static Continuity.Bookmark mark(String id,Continuity.Anchor a,String l){return new Continuity.Bookmark(id,a,l);}
    static void check(boolean v,String label){if(!v)throw new AssertionError(label);count++;}
    interface Attempt{void run()throws Exception;}
    static void reject(Attempt test,String label)throws Exception{try{test.run();throw new AssertionError(label);}catch(IOException|IllegalArgumentException e){count++;}}
    static PortableProgress.Snapshot snap(Continuity.Anchor cursor,Continuity.Bookmark... marks){
        return new PortableProgress.Snapshot(book,cursor,List.of(marks));
    }
    static PortableProgress.Snapshot read(byte[] b)throws IOException{
        return PortableProgress.inspect(new ByteArrayInputStream(b),book);
    }
    static byte[] resign(byte[] b)throws Exception{
        byte[] prefix=Arrays.copyOf(b,b.length-32);
        byte[] digest=MessageDigest.getInstance("SHA-256").digest(prefix);
        System.arraycopy(digest,0,b,b.length-32,32);return b;
    }
    public static void main(String[] args)throws Exception{
        var m1=mark("existing",local,"Already read");
        var m2=mark("new",exported,"Niño 📖");
        var old=snap(local,m1);var saved=snap(exported,m1,m2);
        byte[] b=PortableProgress.export(saved);
        check(read(b).equals(saved),"exact cursor and unicode labels");
        check(Arrays.equals(b,PortableProgress.export(read(b))),"stable bytes");
        reject(()->PortableProgress.inspect(new ByteArrayInputStream(b),other),"wrong edition");
        reject(()->PortableProgress.inspect(new ByteArrayInputStream(b),"guess"),"invalid hash");
        var broken=b.clone();broken[40]^=1;reject(()->read(broken),"checksum");
        reject(()->read(Arrays.copyOf(b,b.length-1)),"truncated");
        reject(()->read(new byte[1024*1024+1]),"size limit");
        reject(()->read(new byte[0]),"empty");
        var unknown=b.clone();ByteBuffer.wrap(unknown).putInt(4,2);resign(unknown);reject(()->read(unknown),"unsupported version");
        reject(()->snap(local,m1,m1),"duplicate identity");
        reject(()->snap(local,mark("bad",a(other,"x","q",0),"x")),"wrong edition mark");
        reject(()->snap(a(other,"x","q",0)),"wrong edition cursor");
        var p=PortableProgress.preview(old,saved,PortableProgress.CursorChoice.KEEP_LOCAL,x->true);
        check(p.added()==1&&p.identical()==1&&!p.cursorChanges(),"merge preview counts");
        check(p.value().cursor().equals(local)&&p.value().marks().equals(List.of(m1,m2)),"keep local progress");
        var q=PortableProgress.preview(old,saved,PortableProgress.CursorChoice.USE_EXPORTED,x->true);
        check(q.cursorChanges()&&q.value().cursor().equals(exported),"explicit exported cursor");
        var fresh=PortableProgress.preview(null,saved,PortableProgress.CursorChoice.USE_EXPORTED,x->true);
        check(fresh.value().equals(saved),"fresh import");
        check(fresh.cursorChanges(),"fresh import needs navigation");
        reject(()->PortableProgress.preview(old,saved,PortableProgress.CursorChoice.KEEP_LOCAL,x->!x.equals(exported)),"cursor rejected");
        reject(()->PortableProgress.preview(old,saved,PortableProgress.CursorChoice.KEEP_LOCAL,x->!x.equals(local)),"bookmark rejected");
        reject(()->PortableProgress.preview(old,snap(exported,mark("existing",exported,"Conflict")),PortableProgress.CursorChoice.KEEP_LOCAL,x->true),"conflict");
        check(old.cursor().equals(local)&&old.marks().equals(List.of(m1)),"existing object unchanged");
        var s=PortableProgress.silentState(q.value());
        check(!s.playing()&&!s.followText()&&s.mode()==Continuity.Mode.READ&&s.eventSequence()==-1,"no autoplay");
        var many=new ArrayList<Continuity.Bookmark>();
        for(int i=0;i<2048;i++)many.add(mark("b"+i,local,""));
        var full=new PortableProgress.Snapshot(book,local,many);
        reject(()->PortableProgress.preview(full,saved,PortableProgress.CursorChoice.KEEP_LOCAL,x->true),"combined count");
        var longMarks=new ArrayList<Continuity.Bookmark>();
        for(int i=0;i<100;i++)longMarks.add(mark("huge"+i,a(book,"chapter","X".repeat(20000),0),""));
        reject(()->PortableProgress.export(new PortableProgress.Snapshot(book,local,longMarks)),"bounded export");
        System.out.println(count+" portable progress assertions passed; no Android writes or device actions.");
    }
}
