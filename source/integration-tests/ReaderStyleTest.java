package com.quietpixel.readiumlab;
public final class ReaderStyleTest {
 private static int n;
 private static void check(boolean ok,String note){n++;if(!ok)throw new AssertionError(note);}
 public static void main(String[] args){
  var s=ReaderStyle.defaults(1f);
  check(s.face()==ReaderStyle.Face.LITERATA,"default book type");
  check(s.paper()==ReaderStyle.Paper.PAPER,"quiet warm paper");
  check(s.sizePercent()==115,"default size");
  check(s.authorLayout(),"preserve author layout");
  check(ReaderStyle.defaults(2f).sizePercent()==220,"large platform font");
  check(ReaderStyle.defaults(Float.NaN).sizePercent()==115,"corrupt scale fallback");
  check(s.withSize(9999).sizePercent()==220,"upper bound");
  check(s.withSize(0).sizePercent()==90,"lower bound");
  check(ReaderStyle.restore("bad",null,115,true).equals(s),"invalid saved font / paper safe fallback");
  check(s.withFace(ReaderStyle.Face.GARAMOND).paper()==s.paper(),"font change leaves paper");
  check(Math.abs(s.effectiveScale()*.508-s.withFace(ReaderStyle.Face.GARAMOND).effectiveScale()*.405)<.00001,"matched x-height starting point");
  check(Math.abs(s.effectiveScale()*.508-s.withFace(ReaderStyle.Face.ATKINSON).effectiveScale()*.496)<.00001,"matched Atkinson x-height");
  check(s.withSize(220).withFace(ReaderStyle.Face.GARAMOND).effectiveScale()<=2.4,"extreme reflow cap");
  check(s.withPaper(ReaderStyle.Paper.NIGHT).face()==s.face(),"paper change leaves font");
  check(!s.withAuthorLayout(false).authorLayout()&&s.authorLayout(),"explicit custom layout");
  for(var p:ReaderStyle.Paper.values()){
   check(ReaderStyle.contrast(p.ink,p.back)>=7.0,"body contrast "+p);
   check(ReaderStyle.contrast(p.muted,p.back)>=4.5,"muted readable "+p);
   check(ReaderStyle.contrast(p.ink,p.highlight)>=4.5,"highlight remains readable "+p);
  }
  System.out.println(n+" style/contrast checks passed (mathematical, actual rendered UI untested).");
 }
}
