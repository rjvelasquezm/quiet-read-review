package com.quietpixel.readiumlab;
public class PlaybackEvidenceGateChecks{
 static int n;static void c(boolean b){if(!b)throw new AssertionError("check "+(n+1));n++;}
 public static void main(String[]args){
  c(PlaybackEvidenceGate.completedAll(true,3,3,false,true));
  c(!PlaybackEvidenceGate.completedAll(false,3,3,false,true));
  c(!PlaybackEvidenceGate.completedAll(true,3,2,false,true));
  c(!PlaybackEvidenceGate.completedAll(true,0,0,false,true));
  c(!PlaybackEvidenceGate.completedAll(true,3,3,true,true));
  c(!PlaybackEvidenceGate.completedAll(true,3,3,false,false));
  c(!PlaybackEvidenceGate.completedAll(true,3,4,false,true));
  String t="A sentence that played.";
  c(PlaybackEvidenceGate.matches(t,t,true,true,true,true));
  c(PlaybackEvidenceGate.matches("A sentence\u00a0that played.",t,true,true,true,true));
  c(!PlaybackEvidenceGate.matches(t,t,false,true,true,true));
  c(!PlaybackEvidenceGate.matches(t,t,true,false,true,true));
  c(!PlaybackEvidenceGate.matches(t,t,true,true,false,true));
  c(!PlaybackEvidenceGate.matches(t,t,true,true,true,false));
  c(!PlaybackEvidenceGate.matches(t,"A different sentence.",true,true,true,true));
  c(!PlaybackEvidenceGate.matches(t,"A sentence that played!",true,true,true,true));
  c(!PlaybackEvidenceGate.matches("short","short",true,true,true,true));
  c(!PlaybackEvidenceGate.matches("a".repeat(5001),"a".repeat(5001),true,true,true,true));
  c(!PlaybackEvidenceGate.matches(null,t,true,true,true,true));
  System.out.println("PlaybackEvidenceGate: "+n+" checks; no physical playback tested");
 }
}
