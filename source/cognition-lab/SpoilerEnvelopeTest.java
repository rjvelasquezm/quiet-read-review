import java.util.*;
public class SpoilerEnvelopeTest{
 static int n;
 static void check(boolean ok,String note){n++;if(!ok)throw new AssertionError(note);}
 static SpoilerEnvelope.Passage p(String book,String id,int para,int start,String text,SpoilerEnvelope.Evidence proof){
     return new SpoilerEnvelope.Passage(book,id,new SpoilerEnvelope.Pos(0,para,start),new SpoilerEnvelope.Pos(0,para,start+text.length()),text,proof);
 }
 public static void main(String[]args){
    String a="a".repeat(64),b="b".repeat(64);
    var x=p(a,"previous",1,0,"A subtle difference.",SpoilerEnvelope.Evidence.AUDIO_COMPLETED);
    var y=p(a,"screen",2,0,"One earlier line.",SpoilerEnvelope.Evidence.PREVIOUSLY_DISPLAYED);
    var z=p(a,"future",5,0,"The ending.",SpoilerEnvelope.Evidence.USER_MARKED);
    var wrong=p(b,"wrong",1,0,"Other novel.",SpoilerEnvelope.Evidence.AUDIO_COMPLETED);
    var mid=p(a,"current",3,0,"Not yet fully reached.",SpoilerEnvelope.Evidence.PREVIOUSLY_DISPLAYED);
    var cursor=new SpoilerEnvelope.Pos(0,3,4);
    var context=SpoilerEnvelope.build(a,cursor,List.of(z,wrong,y,x,mid),1000,true);
    check(context.sources().equals(List.of(x,y)),"only prior same-edition inputs; never current overrun");
    check(context.verifiesQuote("previous","subtle difference"),"source quote exact");
    check(!context.verifiesQuote("future","The ending"),"unreachable spoiler rejected");
    check(!context.verifiesQuote("previous","invented words"),"invented quote rejected");
    check(SpoilerEnvelope.build(a,cursor,List.of(x,y),1000,false).sources().equals(List.of(x)),"strict evidence excludes merely displayed");
    check(SpoilerEnvelope.build(a,new SpoilerEnvelope.Pos(0,0,0),List.of(x),1000,true).sources().isEmpty(),"no source history gives no recap");
    check(SpoilerEnvelope.build(a,cursor,List.of(x,x,y),1000,true).sources().size()==2,"no duplicate passages");
    check(SpoilerEnvelope.build(a,cursor,List.of(x,y),y.exactText().length(),true).sources().equals(List.of(y)),"latest bounded budget");
    try{new SpoilerEnvelope.Passage(a,"bad",new SpoilerEnvelope.Pos(0,0,0),new SpoilerEnvelope.Pos(0,0,1),"wrong length",SpoilerEnvelope.Evidence.USER_MARKED);throw new AssertionError();}catch(IllegalArgumentException expected){n++;}
    System.out.println(n+" spoiler-envelope host assertions passed; prototype not wired into Android.");
 }
}
