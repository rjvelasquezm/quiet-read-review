package com.quietpixel.readiumlab;

/** Don't silently resample or assume a model's rate. The generated audio must agree
 * with the initialized engine, then AudioTrack receives that exact rate. */
final class PcmAudio {
    private PcmAudio(){}
    static short[] toPcm16(float[] pcm,int generatedRate,int engineRate) {
        if(generatedRate!=engineRate||generatedRate<8000||generatedRate>96000)
            throw new IllegalStateException("Generated audio rate does not match the initialized voice.");
        if(pcm==null||pcm.length==0||pcm.length>(long)generatedRate*90)
            throw new IllegalStateException("Invalid generated PCM length.");
        short[] out=new short[pcm.length]; boolean nonzero=false;
        for(int i=0;i<pcm.length;i++){
            if(!Float.isFinite(pcm[i]))throw new IllegalStateException("Non-finite generated PCM.");
            out[i]=(short)Math.round(Math.max(-1f,Math.min(1f,pcm[i]))*32767f);
            nonzero|=out[i]!=0;
        }
        if(!nonzero)throw new IllegalStateException("Empty generated audio.");
        return out;
    }
    /** The bundled voice pads each invocation with several hundred ms of quiet
     * at both edges. Keep conservative attack/release padding and authored
     * punctuation pauses. Never remove any internal quiet, or alter amplitudes.
     * Trim at most 650ms at either edge; tiny or ambiguous clips stay unchanged. */
    static short[] trimModelEdges(short[] pcm,int rate,String source){
        if(pcm==null||pcm.length<rate/3||rate<8000||rate>96000)return pcm;
        int window=Math.max(1,rate/100), first=-1,last=-1;
        final long threshold=90L*90;
        for(int at=0;at<pcm.length;at+=window){
            int end=Math.min(pcm.length,at+window);long squares=0;
            for(int i=at;i<end;i++){long x=pcm[i];squares+=x*x;}
            if(squares>=threshold*(end-at)){if(first<0)first=at;last=end;}
        }
        if(first<0||last-first<rate/10)return pcm;
        String t=source==null?"":source.stripTrailing();
        char end=t.isEmpty()?' ':t.charAt(t.length()-1);
        int tail=".!?…。！？".indexOf(end)>=0?180:";:—–,".indexOf(end)>=0?130:90;
        int lo=Math.min(rate*650/1000,Math.max(0,first-rate*100/1000));
        int hi=Math.max(pcm.length-rate*650/1000,Math.min(pcm.length,last+rate*tail/1000));
        // A tiny adjustment is not worth a cut; preserve the original in that case.
        if(lo<rate*120/1000)lo=0;
        if(pcm.length-hi<rate*120/1000)hi=pcm.length;
        if(lo>=hi||hi-lo<rate/4||lo==0&&hi==pcm.length)return pcm;
        return java.util.Arrays.copyOfRange(pcm,lo,hi);
    }
}
