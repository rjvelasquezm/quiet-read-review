package com.quietpixel.readiumlab;
import java.nio.*;
import java.util.Base64;
public final class SpeechEdgeProbe {
 public static void main(String[] args)throws Exception {
  int rate=Integer.parseInt(args[0]);String phrase=new String(Base64.getDecoder().decode(args[1]),java.nio.charset.StandardCharsets.UTF_8);
  byte[] raw=System.in.readAllBytes();FloatBuffer floats=ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
  float[] input=new float[floats.remaining()];floats.get(input);
  short[] pcm=PcmAudio.toPcm16(input,rate,rate);
  short[] trimmed=PcmAudio.trimModelEdges(pcm,rate,phrase);
  ByteBuffer out=ByteBuffer.allocate(trimmed.length*2).order(ByteOrder.LITTLE_ENDIAN);
  out.asShortBuffer().put(trimmed);System.out.write(out.array());
 }
}
