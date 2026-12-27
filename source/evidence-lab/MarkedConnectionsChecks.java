package com.quietpixel.readiumlab;
import java.util.*;
public class MarkedConnectionsChecks {
 static int n;static String a="a".repeat(64),b="b".repeat(64),c="c".repeat(64),d="d".repeat(64);
 static EvidenceLedger.Evidence e(String book,int par,String t,EvidenceLedger.Proof proof){
   var pos=new EvidenceLedger.Position(0,par,0);var end=new EvidenceLedger.Position(0,par,t.length());
   return new EvidenceLedger.Evidence(EvidenceLedger.receipt(book,pos,end,t,proof),t);}
 static void check(boolean p){if(!p)throw new AssertionError("check "+(n+1));n++;}
 public static void main(String[]args){
    var mark=EvidenceLedger.Proof.USER_MARKED;var played=EvidenceLedger.Proof.AUDIO_COMPLETED;
    var x=e(b,0,"Compounding rewards patient investors who reinvest earnings.",mark);
    var y=e(c,0,"Compounding is strengthened when investors reinvest earnings.",mark);
    var ignored=e(a,0,"Compounding rewards investors who reinvest earnings.",mark);
    var audio=e(d,0,"Compounding rewards investors who reinvest earnings.",played);
    var noise=e(d,1,"There are many other possible ways.",mark);
    var duplicate=e(b,2,"Investors reinvest earnings under compounding.",mark);
    var results=MarkedConnections.find(a,"Compounding occurs when investors reinvest earnings.",List.of(x,y,ignored,audio,noise,duplicate),3);
    check(results.size()==2);
    check(results.stream().noneMatch(m->m.evidence().receipt().book().equals(a)||m.evidence().receipt().proof()==played));
    check(results.stream().map(m->m.evidence().receipt().book()).distinct().count()==2);
    check(results.stream().allMatch(m->m.overlap().size()>=2));
    check(results.get(0).score()>=results.get(1).score());
    check(MarkedConnections.find(a,"There is only that one other thing.",List.of(noise),3).isEmpty());
    check(MarkedConnections.find(a,"unrelated",List.of(x),3).isEmpty());
    check(MarkedConnections.find(a,"Compounding maps completely unrelated vocabulary",List.of(x),3).isEmpty());
    var sp=e(b,0,"Inflación persistente afecta decisiones económicas.",mark);
    var spResults=MarkedConnections.find(a,"Inflacion persistente cambia los incentivos.",List.of(sp),3);
    check(spResults.size()==1);check(spResults.get(0).overlap().contains("inflacion"));
    check(MarkedConnections.find(a,"Inflación persistente",List.of(e(a,0,"Inflación persistente afecta decisiones.",mark)),3).isEmpty());
    check(MarkedConnections.find(a,"Compounding investors earnings",List.of(x,y),1).size()==1);
    try{MarkedConnections.find(a,"a".repeat(5001),List.of(x),3);throw new AssertionError();}catch(IllegalArgumentException e){n++;}
    System.out.println("MarkedConnections: "+n+" checks passed; offline retrieval, not semantic assertions.");
 }
}
