package com.quietpixel.readiumlab;

import java.io.*;
import java.security.*;
import java.util.*;
import java.util.function.Predicate;

/** A user-selected, single-edition, offline progress transfer; no books, model data, credentials,
 * reading history or background playback state. The Android caller must validate locators against
 * the exact already-open edition, preview the merge, and commit with its single writer.
 * A checksum detects corruption, not malicious forgery or ownership. Treat input as untrusted. */
final class PortableProgress {
    private static final int MAGIC=0x51524231, VERSION=1, MAX_BYTES=1024*1024, MAX_MARKS=2048;
    enum CursorChoice { KEEP_LOCAL, USE_EXPORTED }
    record Snapshot(String edition, Continuity.Anchor cursor, List<Continuity.Bookmark> marks) {
        Snapshot {
            if(edition==null||!edition.matches("[a-f0-9]{64}")||cursor==null||
               !edition.equals(cursor.bookRevision())||marks==null||marks.size()>MAX_MARKS)
                throw new IllegalArgumentException("Invalid progress edition or size");
            Set<String> ids=new HashSet<>();
            for(var m:marks)
                if(m==null||m.id()==null||m.id().isBlank()||m.id().length()>256||
                   !ids.add(m.id())||m.anchor()==null||!edition.equals(m.anchor().bookRevision())||
                   m.label()==null||m.label().length()>4096)
                    throw new IllegalArgumentException("Invalid bookmark");
            marks=List.copyOf(marks);
        }
    }
    record Preview(Snapshot value,int added,int identical,boolean cursorChanges) {}
    private static byte[] digest(byte[] b){
        try{return MessageDigest.getInstance("SHA-256").digest(b);}
        catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private static void writeAnchor(DataOutputStream out,Continuity.Anchor a)throws IOException{
        out.writeUTF(a.spineHref());out.writeUTF(a.sourceSentenceId());out.writeInt(a.characterOffset());
    }
    private static Continuity.Anchor readAnchor(DataInputStream in,String edition)throws IOException{
        return new Continuity.Anchor(edition,in.readUTF(),in.readUTF(),in.readInt());
    }
    private static void bound(ByteArrayOutputStream b)throws IOException{
        if(b.size()>MAX_BYTES-32)throw new IOException("Progress transfer too large");
    }
    static byte[] export(Snapshot s)throws IOException{
        ByteArrayOutputStream body=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(body)){
            out.writeInt(MAGIC);out.writeInt(VERSION);out.writeUTF(s.edition);
            writeAnchor(out,s.cursor);out.writeInt(s.marks.size());bound(body);
            for(var mark:s.marks){
                out.writeUTF(mark.id());writeAnchor(out,mark.anchor());out.writeUTF(mark.label());bound(body);
            }
        }
        byte[] data=body.toByteArray();body.write(digest(data));return body.toByteArray();
    }
    /** No disk write or inferred edition mapping. Caller passes the actual file hash. */
    static Snapshot inspect(InputStream source,String expectedEdition)throws IOException{
        if(expectedEdition==null||!expectedEdition.matches("[a-f0-9]{64}"))
            throw new IOException("Actual edition hash required");
        byte[] bytes=source.readNBytes(MAX_BYTES+1);
        if(bytes.length<64||bytes.length>MAX_BYTES)throw new IOException("Invalid progress size");
        byte[] body=Arrays.copyOf(bytes,bytes.length-32);
        if(!MessageDigest.isEqual(digest(body),Arrays.copyOfRange(bytes,bytes.length-32,bytes.length)))
            throw new IOException("Progress checksum mismatch");
        try(var in=new DataInputStream(new ByteArrayInputStream(body))){
            if(in.readInt()!=MAGIC||in.readInt()!=VERSION)throw new IOException("Unknown progress format");
            String edition=in.readUTF();
            if(!expectedEdition.equals(edition))throw new IOException("Different book edition");
            var cursor=readAnchor(in,edition);
            int n=in.readInt();
            if(n<0||n>MAX_MARKS)throw new IOException("Bookmark count");
            List<Continuity.Bookmark> marks=new ArrayList<>();
            for(int i=0;i<n;i++)marks.add(new Continuity.Bookmark(in.readUTF(),readAnchor(in,edition),in.readUTF()));
            if(in.read()!=-1)throw new IOException("Unexpected trailing data");
            return new Snapshot(edition,cursor,marks);
        }catch(IllegalArgumentException e){throw new IOException("Invalid progress metadata",e);}
    }
    /** Pure preview/merge; never overwrites a local bookmark. The caller should keep local cursor by
     * default, and require an explicit decision to use the exported cursor. Reject any invalid
     * locator or conflicting ID instead of silently losing a mark. */
    static Preview preview(Snapshot local,Snapshot incoming,CursorChoice choice,
                           Predicate<Continuity.Anchor> exactLocator)throws IOException{
        Objects.requireNonNull(incoming);Objects.requireNonNull(choice);Objects.requireNonNull(exactLocator);
        if(local!=null&&!local.edition.equals(incoming.edition))throw new IOException("Different book edition");
        if(!exactLocator.test(incoming.cursor))throw new IOException("Export cursor unavailable");
        for(var mark:incoming.marks)if(!exactLocator.test(mark.anchor()))throw new IOException("Export bookmark unavailable");
        Map<String,Continuity.Bookmark> merged=new LinkedHashMap<>();
        if(local!=null)for(var mark:local.marks)merged.put(mark.id(),mark);
        int added=0,identical=0;
        for(var mark:incoming.marks){
            var previous=merged.get(mark.id());
            if(previous==null){merged.put(mark.id(),mark);added++;}
            else if(previous.equals(mark))identical++;
            else throw new IOException("Bookmark identity conflict; existing progress unchanged");
        }
        if(merged.size()>MAX_MARKS)throw new IOException("Combined bookmark limit; nothing erased");
        var cursor=local==null||choice==CursorChoice.USE_EXPORTED?incoming.cursor:local.cursor;
        return new Preview(new Snapshot(incoming.edition,cursor,new ArrayList<>(merged.values())),
            added,identical,local==null||!local.cursor.equals(cursor));
    }
    /** Any later Android journal write must construct a silent state, never a playback command. */
    static Continuity.State silentState(Snapshot value){
        return new Continuity.State(Continuity.Mode.READ,value.cursor,false,false,0,-1,value.marks);
    }
}
