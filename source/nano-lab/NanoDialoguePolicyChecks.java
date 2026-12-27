package com.quietpixel.readiumlab;
public class NanoDialoguePolicyChecks{
 static int n;
 static void c(boolean b){if(!b)throw new AssertionError("check "+(n+1));n++;}
 public static void main(String[] args){
    String a="A cheap loan may cost more over its lifespan.";
    String b="Monthly payments hide the total interest charged.";
    String result="Current: A cheap loan may cost more\nEarlier: Monthly payments hide\nConnection: Both distinguish a visible price from a longer-term cost.";
    var match=NanoDialoguePolicy.parseComparison(a,b,result,true,false);
    c(match!=null);c(match.currentQuote().equals("A cheap loan may cost more"));c(match.earlierQuote().equals("Monthly payments hide"));
    c(NanoDialoguePolicy.parseComparison(b,a,result,true,false)==null);
    c(NanoDialoguePolicy.parseComparison(a,b,result.replace("Monthly payments hide","Monthly losses hide"),true,false)==null);
    c(NanoDialoguePolicy.parseComparison(a,b,result+"\nExtra",true,false)==null);
    c(NanoDialoguePolicy.parseComparison(a,b,result,false,false)==null);
    c(NanoDialoguePolicy.parseComparison(a,b,result,true,true)==null);
    c(NanoDialoguePolicy.parseComparison(a,b,result.replace("Both distinguish","https://example.com"),true,false)==null);
    c(NanoDialoguePolicy.parseComparison(a,b,result.replace("Both distinguish","a\u202Eb"),true,false)==null);
    c(!NanoDialoguePolicy.canCompare("a".repeat(1501),b));
    c(!NanoDialoguePolicy.canCompare(a,"short"));
    c(NanoDialoguePolicy.canCompare("a".repeat(1500),b));
    c(NanoDialoguePolicy.fits(3738,4000));c(!NanoDialoguePolicy.fits(3739,4000));c(!NanoDialoguePolicy.fits(Integer.MAX_VALUE,Integer.MAX_VALUE));c(!NanoDialoguePolicy.fits(-1,4000));
    String q="Evidence: A cheap loan may cost more\nQuestion: What distinguishes the immediate price from the eventual cost?";
    var question=NanoDialoguePolicy.parseQuestion(a,q,true,false);c(question!=null);
    c(NanoDialoguePolicy.parseQuestion(a,q.replace("?","."),true,false)==null);
    c(NanoDialoguePolicy.parseQuestion(a,q+" What else?",true,false)==null);
    c(NanoDialoguePolicy.parseQuestion(a,q.replace("A cheap loan may cost more","A loan is free"),true,false)==null);
    c(NanoDialoguePolicy.parseQuestion(a,q,false,false)==null);
    c(NanoDialoguePolicy.parseQuestion(a,q,true,true)==null);
    String es="Una cuota baja no siempre implica un costo total bajo.";
    c(NanoDialoguePolicy.parseQuestion(es,"Evidence: Una cuota baja\nQuestion: ¿Qué distingue la cuota del costo total?",true,false)!=null);
    String r="The overall cost matters.";
    String feedback="Evidence: A cheap loan may cost more\nNote: Your observation fits the passage; the visible payment and total cost differ.";
    c(NanoDialoguePolicy.parseFeedback(a,r,feedback,true,false)!=null);
    c(NanoDialoguePolicy.parseFeedback(a,"",feedback,true,false)==null);
    c(NanoDialoguePolicy.parseFeedback(a,"a".repeat(601),feedback,true,false)==null);
    c(!NanoDialoguePolicy.validReaction("hello\u0000world"));
    c(NanoDialoguePolicy.parseFeedback(a,r,feedback.replace("A cheap loan may cost more","Nothing happened"),true,false)==null);
    c(NanoDialoguePolicy.parseFeedback(a,r,feedback,false,false)==null);
    c(NanoDialoguePolicy.parseFeedback(a,r,feedback,true,true)==null);
    System.out.println("NanoDialoguePolicy: "+n+" comparison/reflection/feedback checks passed; synthetic outputs, no AI inference");
 }
}
