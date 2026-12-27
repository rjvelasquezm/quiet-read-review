package com.quietpixel.readiumlab;
import java.util.*;
public class NanoRecapPolicyChecks{
 static int n;static void c(boolean b){if(!b)throw new AssertionError("check "+(n+1));n++;}
 public static void main(String[] args){
  var a=List.of("The gate was open but she knocked.","He had been waiting in the hall.");
  String answer="S1 quote: The gate was open\nS1 recap: She chose to knock despite the open gate.\nS2 quote: waiting in the hall\nS2 recap: He was already waiting in the hall.";
  var result=NanoRecapPolicy.parse(a,answer,true,false);c(result.size()==2);c(result.get(1).source()==2);
  c(NanoRecapPolicy.parse(a,answer,false,false).isEmpty());c(NanoRecapPolicy.parse(a,answer,true,true).isEmpty());
  c(NanoRecapPolicy.parse(a,answer.replace("The gate was open","gate was locked"),true,false).isEmpty());
  c(NanoRecapPolicy.parse(a,answer.replace("The gate was open","waiting in the hall"),true,false).isEmpty());
  c(NanoRecapPolicy.parse(a,answer+"\nExtra",true,false).isEmpty());
  c(NanoRecapPolicy.parse(a,answer.replace("She chose","https://example.com"),true,false).isEmpty());
  c(NanoRecapPolicy.parse(a,answer.replace("She chose","text\u202Ehidden"),true,false).isEmpty());
  c(!NanoRecapPolicy.valid(List.of(a.get(0))));c(!NanoRecapPolicy.valid(List.of("a".repeat(901),a.get(1))));
  c(!NanoRecapPolicy.valid(List.of("a".repeat(900),"b".repeat(900),"c".repeat(900))));
  var three=List.of(a.get(0),a.get(1),"The hallway was dark and silent.");
  c(NanoRecapPolicy.parse(three,answer+"\nS3 quote: hallway was dark\nS3 recap: The hallway is described as dark and silent.",true,false).size()==3);
  c(NanoRecapPolicy.parse(three,answer,true,false).isEmpty());
  System.out.println("NanoRecapPolicy: "+n+" checks; simulated outputs only");
 }
}
