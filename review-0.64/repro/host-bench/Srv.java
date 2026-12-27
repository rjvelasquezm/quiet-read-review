package com.quietpixel.readiumlab;
import java.util.*;import java.io.*;import java.nio.*;import java.nio.file.*;import java.nio.charset.StandardCharsets;
/** Batch driver over the app's own unmodified SpeechSegments, PcmAudio and SpeechAlignment. */
public class Srv{
 static String d(String s){return new String(Base64.getDecoder().decode(s),StandardCharsets.UTF_8);}
 public static void main(String[] a)throws Exception{
  var in=new BufferedReader(new InputStreamReader(System.in,StandardCharsets.UTF_8));String l;
  while((l=in.readLine())!=null){var p=l.split("\t",-1);var o=new StringBuilder();
   if(p[0].equals("chunk"))for(var s:SpeechSegments.contextual(d(p[1]),p[2],300))o.append(s.start()+","+s.end()+" ");
   if(p[0].equals("trim")){var b=ByteBuffer.wrap(Files.readAllBytes(Path.of(p[1]))).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();float[] f=new float[b.remaining()];b.get(f);
     int r=Integer.parseInt(p[2]);short[] s=PcmAudio.trimModelEdges(PcmAudio.toPcm16(f,r,r),r,d(p[3]));
     var w=ByteBuffer.allocate(s.length*2).order(ByteOrder.LITTLE_ENDIAN);w.asShortBuffer().put(s);Files.write(Path.of(p[1]+".s16"),w.array());o.append(s.length);}
   if(p[0].equals("map")){int n=p.length>4&&!p[4].isEmpty()?p[4].split(",").length:0;String[] t=new String[n];float[] ts=new float[n];var tk=n==0?new String[0]:p[4].split(",");var tt=n==0?new String[0]:p[5].split(",");
     for(int i=0;i<n;i++){t[i]=d(tk[i].substring(1));ts[i]=Float.parseFloat(tt[i]);}
     for(var m:SpeechAlignment.map(d(p[1]),t,ts,Integer.parseInt(p[2]),Integer.parseInt(p[3])))o.append(m.start()+","+m.frame()+" ");}
   System.out.println(o);System.out.flush();}
 }}
