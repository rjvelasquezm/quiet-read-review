package com.quietpixel.readiumlab;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** Bounded private source receipts, not a reading activity tracker. No passage text or timestamps
 * are persisted. The caller must first prove the source span, and only explicit marks or physically
 * completed audio are admissible. Displayed text is deliberately not treated as comprehension. */
public final class EvidenceLedger {
    public static final int MAX_RECORDS=64;
    private static final int MAGIC=0x51455231, VERSION=1, MAX_BYTES=16384;
    public enum Proof { USER_MARKED, AUDIO_COMPLETED }
    public record Position(int spine,int paragraph,int offset) implements Comparable<Position> {
        public Position { if(spine<0||paragraph<0||offset<0)throw new IllegalArgumentException("position");}
        @Override public int compareTo(Position p){
            int c=Integer.compare(spine,p.spine);if(c!=0)return c;
            c=Integer.compare(paragraph,p.paragraph);return c!=0?c:Integer.compare(offset,p.offset);
        }
    }
    public record Receipt(String book,Position start,Position end,String digest,Proof proof) {
        public Receipt {
            if(!hash(book)||!hash(digest)||start==null||end==null||proof==null||
               start.spine!=end.spine||start.paragraph!=end.paragraph||
               end.offset-start.offset<8||end.offset-start.offset>5000)
                throw new IllegalArgumentException("invalid receipt");
        }
        public boolean verifies(String exact){
            return exact!=null&&exact.length()==end.offset-start.offset&&digest.equals(shaText(exact));
        }
    }
    public record Evidence(Receipt receipt,String text) {
        public Evidence{if(receipt==null||!receipt.verifies(text))throw new IllegalArgumentException("source mismatch");}
    }
    private final String book;
    private final List<Receipt> records;
    public EvidenceLedger(String book,List<Receipt> records){
        if(!hash(book)||records.size()>MAX_RECORDS)throw new IllegalArgumentException("invalid ledger");
        this.book=book;Set<String> ids=new HashSet<>();
        for(Receipt r:records)if(!book.equals(r.book)||!ids.add(identity(r)))throw new IllegalArgumentException("duplicate/wrong edition");
        this.records=List.copyOf(records);
    }
    public static final class CapacityException extends IllegalStateException {
        public CapacityException(){super("Remembered passage limit reached");}
    }
    public static EvidenceLedger empty(String book){return new EvidenceLedger(book,List.of());}
    public String book(){return book;}
    public List<Receipt> records(){return records;}
    /** Exact selection or actually completed utterance only. No text retained in receipt. */
    public static Receipt receipt(String book,Position start,Position end,String text,Proof kind){
        Receipt r=new Receipt(book,start,end,shaText(text),kind);
        if(!r.verifies(text)||text.isBlank())throw new IllegalArgumentException("span length or text");
        return r;
    }
    public EvidenceLedger remember(Receipt receipt){
        if(!book.equals(receipt.book))throw new IllegalArgumentException("wrong edition");
        var copy=new ArrayList<>(records);
        String key=identity(receipt);int old=-1;
        for(int i=0;i<copy.size();i++)if(identity(copy.get(i)).equals(key)){old=i;break;}
        if(old>=0){
            // Preserve explicit user marks instead of weakening them into automatic played receipts.
            if(copy.get(old).proof==Proof.USER_MARKED&&receipt.proof!=Proof.USER_MARKED)return this;
            copy.remove(old);
        }
        if(copy.size()==MAX_RECORDS){
            // Prefer evicting played evidence. A new played event can never erase a user's only marks.
            int played=-1;for(int i=0;i<copy.size();i++)if(copy.get(i).proof==Proof.AUDIO_COMPLETED){played=i;break;}
            if(played<0){
                if(receipt.proof==Proof.AUDIO_COMPLETED)return this;
                throw new CapacityException();
            }
            copy.remove(played);
        }
        copy.add(receipt);return new EvidenceLedger(book,copy);
    }
    public EvidenceLedger forget(Receipt receipt){
        if(!book.equals(receipt.book))throw new IllegalArgumentException("wrong edition");
        var next=new ArrayList<>(records);next.removeIf(r->identity(r).equals(identity(receipt)));
        return new EvidenceLedger(book,next);
    }
    /** Only earlier exact positions, no cursor-crossing spans and no based-on-percentage approximation.
     * Source reconstruction is a separate mandatory digest gate; snapshot is ordered by position. */
    public List<Receipt> before(Position cursor,int max){
        if(cursor==null||max<1||max>16)throw new IllegalArgumentException("cursor or cap");
        var ordered=records.stream().filter(r->r.end.compareTo(cursor)<=0)
            .sorted(Comparator.comparing(Receipt::end).reversed().thenComparing(Receipt::start)).toList();
        var kept=new ArrayList<Receipt>();
        for(var r:ordered){
            if(kept.stream().anyMatch(k->r.start.compareTo(k.end)<0&&k.start.compareTo(r.end)<0))continue;
            kept.add(r);if(kept.size()==max)break;
        }
        kept.sort(Comparator.comparing(Receipt::start));return List.copyOf(kept);
    }
    public byte[] encode() throws IOException{
        var body=new ByteArrayOutputStream();
        try(var out=new DataOutputStream(body)){
            out.writeInt(MAGIC);out.writeInt(VERSION);out.writeUTF(book);out.writeInt(records.size());
            for(Receipt r:records){
                out.writeInt(r.start.spine);out.writeInt(r.start.paragraph);out.writeInt(r.start.offset);
                out.writeInt(r.end.offset);out.writeUTF(r.digest);out.writeByte(r.proof.ordinal());
            }
        }
        byte[] bytes=body.toByteArray();
        if(bytes.length+32>MAX_BYTES)throw new IOException("ledger size");
        body.write(sha(bytes));return body.toByteArray();
    }
    public static EvidenceLedger decode(String book,byte[] blob)throws IOException{
        if(blob==null||blob.length<64||blob.length>MAX_BYTES)throw new IOException("invalid ledger size");
        byte[] body=Arrays.copyOf(blob,blob.length-32),digest=Arrays.copyOfRange(blob,blob.length-32,blob.length);
        if(!MessageDigest.isEqual(sha(body),digest))throw new IOException("ledger checksum");
        try(var in=new DataInputStream(new ByteArrayInputStream(body))){
            if(in.readInt()!=MAGIC||in.readInt()!=VERSION||!book.equals(in.readUTF()))throw new IOException("ledger edition");
            int n=in.readInt();if(n<0||n>MAX_RECORDS)throw new IOException("record count");
            var list=new ArrayList<Receipt>();
            for(int i=0;i<n;i++){
                int s=in.readInt(),p=in.readInt(),start=in.readInt(),end=in.readInt();
                String hash=in.readUTF();int reason=in.readUnsignedByte();
                if(reason>=Proof.values().length)throw new IOException("bad proof");
                list.add(new Receipt(book,new Position(s,p,start),new Position(s,p,end),hash,Proof.values()[reason]));
            }
            if(in.read()!=-1)throw new IOException("trailing bytes");return new EvidenceLedger(book,list);
        }catch(IllegalArgumentException e){throw new IOException("invalid ledger record",e);}
    }
    private static String identity(Receipt r){return r.start.spine+":"+r.start.paragraph+":"+r.start.offset+":"+r.end.offset+":"+r.digest;}
    private static boolean hash(String s){return s!=null&&s.matches("[a-f0-9]{64}");}
    private static String shaText(String s){byte[] bytes=sha(Objects.requireNonNull(s).getBytes(StandardCharsets.UTF_8));StringBuilder out=new StringBuilder(64);for(byte b:bytes){int v=b&255;out.append("0123456789abcdef".charAt(v>>>4)).append("0123456789abcdef".charAt(v&15));}return out.toString();}
    private static byte[] sha(byte[] bytes){try{return MessageDigest.getInstance("SHA-256").digest(bytes);}catch(NoSuchAlgorithmException e){throw new AssertionError(e);}}
}
