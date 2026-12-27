package com.quietpixel.readiumlab

import android.content.Context
import android.os.SystemClock
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/**
 * Debug test-only tap around the REAL Android PCM output, not a fake track.
 * The capture is scoped to the SHA of the bundled synthetic EPUB. It never
 * records imported books, microphone/other app audio, or unplayed queued PCM.
 *
 * An observed advancing AudioTrack head and its acknowledged nonzero sample
 * are digital playback evidence only: a muted device, wrong route, speaker
 * failure or synthesized wrong words can still require acoustic observation.
 * The bounded head-confirmed WAV excerpts let a separate reviewer listen to
 * the first commands instead of trusting the narrator's own locator metadata.
 */
internal class DiagnosticPcmCapture(
    private val now:()->Long = SystemClock::elapsedRealtime,
    private val delegate:LocalPcmOutputFactory=AndroidPcmOutputFactory
):AutoCloseable{
    data class Mark(val atMs:Long,val lastId:Int,val heads:Map<Int,Long>)
    data class StreamEvidence(val id:Int,val createdMs:Long,val rate:Int,val accepted:Long,val head:Long,
        val firstNonzeroFrame:Long?,val firstSignalMs:Long?,val lastAdvanceMs:Long?,val playing:Boolean,
        val pausedMs:Long?,val releasedMs:Long?,val capturedHeadSamples:Int)
    private class Stream(val id:Int,val rate:Int,val createdMs:Long,val samples:ShortArray){
        var accepted=0L
        var head=0L
        var firstNonzeroFrame:Long?=null
        var firstSignalMs:Long?=null
        var lastAdvanceMs:Long?=null
        var playing=false
        var pausedMs:Long?=null
        var releasedMs:Long?=null
        fun evidence()=StreamEvidence(id,createdMs,rate,accepted,head,firstNonzeroFrame,firstSignalMs,lastAdvanceMs,playing,pausedMs,releasedMs,minOf(head,accepted,samples.size.toLong()).coerceAtLeast(0L).toInt())
    }
    // Fixed global budget; no disk, waits, inference, or file I/O on audio path.
    // ~900 KB PCM max, <=1.2 MB base64. More streams are still instrumented.
    private val streams=ArrayList<Stream>()
    private var id=0
    private var remaining=450_000
    private var closed=false
    private var overflow=false
    private val lock=Any()
    internal val factory=LocalPcmOutputFactory{rate->
        val raw=delegate.create(rate)
        val s=synchronized(lock){
            val capacity=if(!closed&&streams.size<32)minOf(remaining,rate*2)else 0
            remaining-=capacity
            Stream(++id,rate,now(),ShortArray(capacity)).also{
                if(!closed&&streams.size<32)streams.add(it)else overflow=true
            }
        }
        object:LocalPcmOutput{
            override fun fitShortClip(frames:Int)=raw.fitShortClip(frames)
            override fun write(data:ShortArray,offset:Int,count:Int):Int{
                val written=raw.write(data,offset,count)
                if(written>0)synchronized(lock){
                    if(!closed){
                        val safe=written.coerceAtMost(count).coerceAtMost(data.size-offset)
                        val copy=minOf(safe,(s.samples.size-s.accepted).coerceAtLeast(0).toInt())
                        if(copy>0)System.arraycopy(data,offset,s.samples,s.accepted.toInt(),copy)
                        // Work is only linear until first nontrivial signal is found.
                        if(s.firstNonzeroFrame==null){
                            val signal=(0 until safe).firstOrNull{ kotlin.math.abs(data[offset+it].toInt())>=128 }
                            if(signal!=null)s.firstNonzeroFrame=s.accepted+signal
                        }
                        s.accepted+=safe
                    }
                }
                return written
            }
            override fun play(){raw.play();synchronized(lock){if(!closed){s.playing=true;s.pausedMs=null}}}
            override val playing:Boolean get()=raw.playing
            override val head:Long get()=raw.head.also{observe(s,it)}
            override val underruns:Int get()=raw.underruns
            override fun pause(){
                raw.pause()
                runCatching{observe(s,raw.head)}
                synchronized(lock){s.playing=false;s.pausedMs=now()}
            }
            override fun release(){
                runCatching{observe(s,raw.head)}
                try{raw.release()}finally{synchronized(lock){s.playing=false;s.releasedMs=now()}}
            }
        }
    }

    private fun observe(s:Stream,head:Long)=synchronized(lock){
        if(!closed&&head>s.head){
            s.head=head;s.lastAdvanceMs=now()
            val first=s.firstNonzeroFrame
            if(first!=null&&head>first&&s.firstSignalMs==null)s.firstSignalMs=now()
        }
    }
    fun installForSyntheticFixture(context:Context,selectedBookId:String?){
        check(BuildConfig.DEBUG)
        val hash=MessageDigest.getInstance("SHA-256")
        context.assets.open("fidelity.epub").use{input->
            val bytes=ByteArray(8192)
            while(true){val n=input.read(bytes);if(n<0)break;hash.update(bytes,0,n)}
        }
        val fixture=hash.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
        check(selectedBookId==fixture){"Diagnostic capture requires the exact packaged synthetic fixture"}
        LocalPcmOutputDiagnostics.debugBookId=fixture
        LocalPcmOutputDiagnostics.debugFactory=factory
    }
    fun mark():Mark=synchronized(lock){Mark(now(),id,streams.associate{it.id to it.head})}
    fun snapshot():List<StreamEvidence> = synchronized(lock){streams.map{it.evidence()}}
    fun firstFreshSignal(mark:Mark):StreamEvidence?=snapshot().filter{it.id>mark.lastId&&it.firstSignalMs!=null}.minByOrNull{it.firstSignalMs!!}
    fun quiet():Boolean=snapshot().none{it.playing}
    fun advancedAfter(mark:Mark):Boolean=snapshot().any{it.head>(mark.heads[it.id]?:0L)}
    fun oldStreamsStopped(withRespectTo:Mark):Boolean=snapshot().filter{it.id<=withRespectTo.lastId}.none{it.playing}
    fun summary():JSONArray=synchronized(lock){
        JSONArray().also{array->streams.forEach{s->
            array.put(JSONObject().put("track",s.id).put("rate",s.rate).put("createdMs",s.createdMs)
                .put("acceptedSamples",s.accepted).put("observedHead",s.head)
                .put("firstNonzeroSample",s.firstNonzeroFrame?:JSONObject.NULL)
                .put("firstNonzeroReachedHeadMs",s.firstSignalMs?:JSONObject.NULL)
                .put("lastHeadAdvanceMs",s.lastAdvanceMs?:JSONObject.NULL)
                .put("pausedMs",s.pausedMs?:JSONObject.NULL).put("releasedMs",s.releasedMs?:JSONObject.NULL)
                .put("playing",s.playing).put("wavCapturedHeadSamples",s.evidence().capturedHeadSamples))
        }}
    }
    private fun wavBytes(samples:ShortArray,n:Int,rate:Int):ByteArray{
        val b=ByteBuffer.allocate(44+n*2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36+n*2).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1.toShort()).putShort(1.toShort()).putInt(rate).putInt(rate*2).putShort(2.toShort())
            .putShort(16.toShort()).put("data".toByteArray()).putInt(n*2)
        repeat(n){b.putShort(samples[it])}
        return b.array()
    }
    /** Snapshot only frames confirmed by the head. Called on the IO dispatcher,
     * after stopping the test playback. Never put base64 audio into logcat. */
    fun digitalExcerpts():JSONArray=synchronized(lock){
        JSONArray().also{array->streams.forEach{s->
            val n=s.evidence().capturedHeadSamples
            if(n>0)array.put(JSONObject().put("track",s.id).put("sampleRate",s.rate)
                .put("headConfirmedSamples",n).put("wavBase64",Base64.encodeToString(wavBytes(s.samples,n,s.rate),Base64.NO_WRAP)))
        }}
    }
    fun completeTrace():Boolean=synchronized(lock){!overflow}
    override fun close(){
        if(LocalPcmOutputDiagnostics.debugFactory===factory){
            LocalPcmOutputDiagnostics.debugFactory=null
            LocalPcmOutputDiagnostics.debugBookId=null
        }
        synchronized(lock){closed=true;streams.forEach{s->s.samples.fill(0)};streams.clear()}
    }
}
