package com.quietpixel.readiumlab;
import java.util.*;
import java.nio.charset.StandardCharsets;
import java.io.*;
public class SpeechAlignmentProbe {
 public static void main(String[] args)throws Exception{
  var in=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));
  String source=new String(Base64.getDecoder().decode(in.readLine()),StandardCharsets.UTF_8);
  int rate=Integer.parseInt(in.readLine()),frames=Integer.parseInt(in.readLine());
  List<String> tokens=new ArrayList<>();List<Float> timestamps=new ArrayList<>();
  String line;while((line=in.readLine())!=null){String[] p=line.split("\t",2);timestamps.add(Float.parseFloat(p[0]));tokens.add(new String(Base64.getDecoder().decode(p[1]),StandardCharsets.UTF_8));}
  float[] ts=new float[timestamps.size()];for(int i=0;i<ts.length;i++)ts[i]=timestamps.get(i);
  for(var m:SpeechAlignment.map(source,tokens.toArray(String[]::new),ts,rate,frames))
    System.out.println(m.start()+"\t"+m.end()+"\t"+m.frame());
 }
}
