package com.quietpixel.readiumlab;
import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;

/** Versioned, checksummed local journal for one immutable publication.
 * Only confirmed, semantic cursor positions are supplied by the caller.
 * Two alternating snapshots retain the last valid commit across a partial write.
 * Single writer per publication; Android adapter must serialize saves off the UI thread.
 */
final class PositionJournal {
    private static final int MAGIC=0x51525031, FORMAT=1, MAX_BYTES=1024*1024, MAX_BOOKMARKS=2048;
    private final Path folder;
    private final String revision;
    enum Status { NEW, OK, RECOVERED }
    record Loaded(Status status, long sequence, Continuity.State state) {}
    private record Candidate(long seq, Continuity.State state) {}
    PositionJournal(Path folder, String revision) {
        this.folder=Objects.requireNonNull(folder);
        if(revision==null || revision.isBlank()) throw new IllegalArgumentException("Publication revision required");
        this.revision=revision;
    }
    private Path slot(int n){return folder.resolve("position-"+n+".bin");}
    private static byte[] digest(byte[] bytes) {
        try{return MessageDigest.getInstance("SHA-256").digest(bytes);}
        catch(NoSuchAlgorithmException e){throw new AssertionError(e);}
    }
    private void anchor(DataOutputStream out, Continuity.Anchor anchor) throws IOException {
        if(!revision.equals(anchor.bookRevision())) throw new IOException("Different publication revision");
        out.writeUTF(anchor.bookRevision());out.writeUTF(anchor.spineHref());
        out.writeUTF(anchor.sourceSentenceId());out.writeInt(anchor.characterOffset());
    }
    private Continuity.Anchor anchor(DataInputStream in) throws IOException {
        Continuity.Anchor anchor=new Continuity.Anchor(in.readUTF(),in.readUTF(),in.readUTF(),in.readInt());
        if(!revision.equals(anchor.bookRevision()))throw new IOException("Different publication revision");
        return anchor;
    }
    private byte[] encode(long seq,Continuity.State state) throws IOException {
        if(state.generation()<0)throw new IOException("Invalid state generation");
        if(state.bookmarks().size()>MAX_BOOKMARKS)throw new IOException("Bookmark limit reached");
        ByteArrayOutputStream buffer=new ByteArrayOutputStream();
        try(DataOutputStream out=new DataOutputStream(buffer)){
            out.writeInt(MAGIC);out.writeInt(FORMAT);out.writeLong(seq);
            out.writeUTF(state.mode().name());out.writeLong(state.generation());
            anchor(out,state.cursor());out.writeInt(state.bookmarks().size());
            Set<String> ids=new HashSet<>();
            for(var b:state.bookmarks()){
                if(b.id()==null||b.id().isBlank()||!ids.add(b.id()))throw new IOException("Invalid bookmark identity");
                out.writeUTF(b.id());anchor(out,b.anchor());out.writeUTF(b.label());
                if(buffer.size()>MAX_BYTES-32)throw new IOException("Snapshot too large");
            }
        }
        byte[] payload=buffer.toByteArray();
        if(payload.length>MAX_BYTES-32)throw new IOException("Snapshot too large");
        buffer.write(digest(payload));
        return buffer.toByteArray();
    }
    private Candidate decode(Path p) throws IOException{
        long len=Files.size(p);
        if(len<56 || len>MAX_BYTES)throw new IOException("Invalid snapshot length");
        byte[] bytes=Files.readAllBytes(p);
        if(bytes.length!=len)throw new IOException("Snapshot changed during read");
        byte[] payload=Arrays.copyOf(bytes,bytes.length-32);
        if(!MessageDigest.isEqual(digest(payload),Arrays.copyOfRange(bytes,bytes.length-32,bytes.length)))
            throw new IOException("Snapshot checksum failed");
        try(DataInputStream in=new DataInputStream(new ByteArrayInputStream(payload))){
            if(in.readInt()!=MAGIC || in.readInt()!=FORMAT)throw new IOException("Unsupported snapshot format");
            long seq=in.readLong(); if(seq<1)throw new IOException("Invalid snapshot sequence");
            var mode=Continuity.Mode.valueOf(in.readUTF());
            long generation=in.readLong();if(generation<0 || generation==Long.MAX_VALUE)throw new IOException("Invalid generation");
            var cursor=anchor(in);int count=in.readInt();
            if(count<0||count>MAX_BOOKMARKS)throw new IOException("Invalid bookmark count");
            var marks=new ArrayList<Continuity.Bookmark>();var ids=new HashSet<String>();
            for(int i=0;i<count;i++){
                String id=in.readUTF();if(id.isBlank()||!ids.add(id))throw new IOException("Duplicate bookmark");
                marks.add(new Continuity.Bookmark(id,anchor(in),in.readUTF()));
            }
            if(in.read()!=-1)throw new IOException("Trailing snapshot data");
            // Persisted playback is never resumed automatically. A fresh callback generation is issued.
            var state=new Continuity.State(mode,cursor,false,mode==Continuity.Mode.IMMERSIVE,generation,-1,marks);
            return new Candidate(seq,Continuity.restore(state));
        }catch(IllegalArgumentException e){throw new IOException("Invalid snapshot",e);}
    }
    synchronized Loaded load() throws IOException {
        Candidate best=null;
        int bad=0, present=0;
        for(int i=0;i<2;i++){
            Path p=slot(i); if(!Files.exists(p,LinkOption.NOFOLLOW_LINKS))continue;present++;
            try{
                Candidate c=decode(p);
                if((c.seq&1)!=i)throw new IOException("Wrong journal slot");
                if(best==null||c.seq>best.seq)best=c;
            }catch(IOException e){bad++;}
        }
        if(present==0)return new Loaded(Status.NEW,0,null);
        if(best==null)throw new IOException("No valid position snapshot. Keep damaged records for recovery.");
        return new Loaded(bad==0?Status.OK:Status.RECOVERED,best.seq,best.state);
    }
    /** Call only after the user has accepted the explicitly reported previous position.
     * Retain damaged bytes in a separate file instead of overwriting them.
     */
    synchronized Path confirmRecovery(long expectedSequence) throws IOException {
        Loaded previous=load();
        if(previous.status!=Status.RECOVERED || previous.sequence!=expectedSequence)
            throw new IOException("Recovery state changed; reload before confirming");
        Path damaged=slot(1-(int)(expectedSequence&1));
        Path archive=folder.resolve("position-recovery-"+UUID.randomUUID()+".damaged");
        Files.move(damaged,archive,StandardCopyOption.ATOMIC_MOVE);
        return archive;
    }
    synchronized long save(Continuity.State state) throws IOException {
        // Do not clear an unreadable or wrong-edition journal. Recovery requires an explicit UI decision.
        Loaded previous=load();
        if(previous.status==Status.RECOVERED)throw new IOException("Recovery confirmation required before replacing damaged snapshot");
        long seq=Math.addExact(previous.sequence,1L);
        byte[] snapshot=encode(seq,state);
        Files.createDirectories(folder);
        Path temp=Files.createTempFile(folder,"position-",".tmp");
        try {
            try(FileOutputStream out=new FileOutputStream(temp.toFile())){
                out.write(snapshot);out.getFD().sync();
            }
            Files.move(temp,slot((int)(seq&1)),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            return seq;
        }finally{Files.deleteIfExists(temp);}
    }
}
