package com.quietpixel.readiumlab;

import java.io.*;
import java.nio.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;

/** Host-only bridge for exact production segment ranges and PCM conversion.
 * Reads synthetic test text or raw floats from stdin; never stores audio. */
public final class SpeechPipelineProbe {
    public static void main(String[] args)throws Exception{
        if(args.length==0)throw new IllegalArgumentException("mode");
        if(args[0].equals("split")||args[0].equals("narration")){
            String text=new String(System.in.readAllBytes(),StandardCharsets.UTF_8);
            for(var s:(args[0].equals("narration")?SpeechSegments.narration(text,args[1]):SpeechSegments.split(text))){
                System.out.println(s.start()+"\t"+s.end()+"\t"+Base64.getEncoder().encodeToString(
                    text.substring(s.start(),s.end()).getBytes(StandardCharsets.UTF_8)));
            }
        }else if(args[0].equals("pcm")){
            int sampleRate=Integer.parseInt(args[1]);
            var bytes=System.in.readAllBytes();
            if(bytes.length%4!=0)throw new IllegalArgumentException("PCM length");
            var input=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer();
            float[] pcm=new float[input.remaining()];input.get(pcm);
            short[] output=PcmAudio.toPcm16(pcm,sampleRate,sampleRate);
            int peak=0;for(short x:output)peak=Math.max(peak,Math.abs((int)x));
            System.out.println(output.length+"\t"+peak);
        }else throw new IllegalArgumentException("mode");
    }
}
