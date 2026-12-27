package com.quietpixel.readiumlab;
import java.util.*;
import java.io.*;
public final class EvidenceLedgerChecks {
 static int n;
 static String book="a".repeat(64),other="b".repeat(64);
 static void check(boolean b){if(!b)throw new AssertionError("check "+(n+1));n++;}
 static EvidenceLedger.Position p(int s,int p,int c){return new EvidenceLedger.Position(s,p,c);}
 static EvidenceLedger.Receipt r(String b,int s,int p,int c,String text,EvidenceLedger.Proof proof){
     return EvidenceLedger.receipt(b,p(s,p,c),p(s,p,c+text.length()),text,proof);}
 static void reject(Run r)throws Exception{n++;try{r.go();}catch(IllegalArgumentException|IOException e){return;}throw new AssertionError("expected rejection "+n);}
 interface Run{void go()throws Exception;}
 public static void main(String[]args)throws Exception{
   var marked=EvidenceLedger.Proof.USER_MARKED;var audio=EvidenceLedger.Proof.AUDIO_COMPLETED;
   var a=r(book,0,1,0,"A marked sentence.",marked);
   var b=r(book,0,2,0,"A played sentence.",audio);
   var c=r(book,1,0,5,"A future sentence.",marked);
   var l=EvidenceLedger.empty(book).remember(a).remember(b).remember(c);
   check(l.records().size()==3);check(a.verifies("A marked sentence."));check(!a.verifies("A faked sentence."));
   check(!a.verifies("A marked sentence"));
   reject(()->new EvidenceLedger.Evidence(a,"wrong"));
   check(l.before(p(0,2,0),3).equals(List.of(a)));
   check(l.before(p(0,2,b.end().offset()),3).equals(List.of(a,b)));
   check(l.before(p(0,1,3),3).isEmpty());check(l.before(p(0,0,0),3).isEmpty());
   check(l.before(p(1,0,6),3).equals(List.of(a,b)));
   check(l.before(p(2,0,0),2).equals(List.of(b,c)));
   reject(()->l.remember(r(other,0,0,0,"Another edition",marked)));
   reject(()->EvidenceLedger.receipt(book,p(0,0,2),p(0,0,3),"not enough",audio));
   reject(()->EvidenceLedger.receipt(book,p(0,0,0),p(1,0,10),"not enough",audio));
   check(l.remember(r(book,0,1,0,"A marked sentence.",audio)).records().get(0).proof()==marked);
   check(l.remember(a).records().size()==3);
   var overlap=r(book,0,1,2,"marked sentence.",audio);check(l.remember(overlap).before(p(0,2,0),4).size()==1);
   var bytes=l.encode();check(!new String(bytes,java.nio.charset.StandardCharsets.ISO_8859_1).contains("A marked sentence."));
   var restored=EvidenceLedger.decode(book,bytes);check(restored.records().equals(l.records()));
   reject(()->EvidenceLedger.decode(other,bytes));var corrupt=bytes.clone();corrupt[10]^=1;reject(()->EvidenceLedger.decode(book,corrupt));
   reject(()->EvidenceLedger.decode(book,Arrays.copyOf(bytes,bytes.length-2)));
   reject(()->new EvidenceLedger(book,List.of(a,a)));
   var filled=EvidenceLedger.empty(book);for(int i=0;i<64;i++)filled=filled.remember(r(book,0,i,0,"I explicitly marked this "+i,marked));
   check(filled.records().size()==64);check(filled.remember(r(book,2,1,0,"Something played",audio))==filled);
   try{filled.remember(r(book,2,1,0,"Something marked",marked));throw new AssertionError("silent explicit eviction");}
   catch(EvidenceLedger.CapacityException expected){n++;}
   check(filled.records().size()==64);
   var trimmed=filled.forget(filled.records().get(0));check(trimmed.records().size()==63);
   check(trimmed.remember(r(book,2,1,0,"Something marked",marked)).records().size()==64);
   reject(()->l.forget(r(other,0,0,0,"Different book",marked)));
   check(l.forget(a).records().equals(List.of(b,c)));
   var mix=EvidenceLedger.empty(book).remember(b);for(int i=0;i<63;i++)mix=mix.remember(r(book,0,i+3,0,"Another mark "+i,marked));
   check(mix.remember(r(book,2,1,0,"Newest explicit mark",marked)).records().stream().allMatch(x->x.proof()==marked));
   // Exact same-length source modification is still rejected.
   check(!a.verifies("A marked sentencf."));
   System.out.println("EvidenceLedger: "+n+" checks passed (no source text stored, no actual audio assumption)");
 }
}
