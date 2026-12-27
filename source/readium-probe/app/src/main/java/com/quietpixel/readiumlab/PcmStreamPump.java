package com.quietpixel.readiumlab;

/** One mono PCM frame is one short. Only the caller's main-looper owns this cursor.
 * Partial/zero nonblocking writes are normal. Playback completion requires BOTH all
 * input queued and the track's playback head reaching the end, not merely a write. */
final class PcmStreamPump {
    interface Sink { int write(short[] data,int offset,int count); }
    private final short[] pcm;
    private final int chunk;
    private int queued;
    private long observedFrames;
    PcmStreamPump(short[] pcm,int chunk){
        if(pcm==null||pcm.length==0||chunk<=0)throw new IllegalArgumentException("Empty audio stream.");
        this.pcm=pcm;this.chunk=chunk;
    }
    int queued(){return queued;}
    int total(){return pcm.length;}
    long observedFrames(){return observedFrames;}
    void pump(Sink sink){
        int remaining=pcm.length-queued;
        if(remaining==0)return;
        int amount=Math.min(remaining,chunk);
        int written=sink.write(pcm,queued,amount);
        if(written<0)throw new IllegalStateException("Android audio write error "+written+".");
        if(written>amount)throw new IllegalStateException("Android audio write returned an invalid count.");
        queued+=written;
    }
    /** Fill available capacity in bounded nonblocking chunks. Stop immediately on
     * a short/zero write, so no busy loop when Android's buffer is full. */
    void fill(Sink sink,int maxWrites){
        if(maxWrites<=0)throw new IllegalArgumentException("Invalid write budget");
        for(int i=0;i<maxWrites&&queued<pcm.length;i++){
            int before=queued;
            int requested=Math.min(pcm.length-queued,chunk);
            pump(sink);
            if(queued-before<requested)return;
        }
    }
    boolean observe(long frames){
        if(frames<observedFrames||frames>(long)queued)
            throw new IllegalStateException("Android playback position became invalid.");
        observedFrames=frames;
        return queued==pcm.length&&frames==pcm.length;
    }
}
