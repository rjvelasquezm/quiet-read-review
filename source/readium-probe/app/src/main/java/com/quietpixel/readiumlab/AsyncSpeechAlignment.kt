package com.quietpixel.readiumlab

import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.atomic.AtomicBoolean

/** Optional timing model, isolated from the TTS worker and Android output.
 *
 * Native Whisper construction/decode cannot be interrupted safely. Canceling
 * drops queued work and discards in-flight results; no canceled/warming decode
 * can delay synthesis or the first PCM write, or publish a stale timing map.
 * Own and release the recognizer on its own worker only. A bounded queue keeps
 * optional alignment from accumulating entire chapters.
 */
internal class AsyncSpeechAlignment(private val create:()->AlignmentBackend):AutoCloseable {
    internal interface AlignmentBackend:AutoCloseable {
        fun align(text:String,samples:ShortArray,rate:Int,language:String,canceled:AtomicBoolean):List<SpeechAlignment.Mark>
    }
    private val closed=AtomicBoolean(false)
    private val lock=Any()
    private val worker=ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,LinkedBlockingQueue<Runnable>()){r->
        Thread(r,"QuietRead-alignment").apply{priority=Thread.MIN_PRIORITY;isDaemon=true}
    }
    private var backend:AlignmentBackend?=null // worker-owned
    private inner class Task(
        private val text:String,private val clip:SupertonicNarrator.Clip,private val language:String,
        val canceled:AtomicBoolean,private val offset:Int
    ):Runnable{
        override fun run(){
            if(closed.get()||canceled.get())return
            val marks=try{
                val recognizer=backend?:create().also{backend=it}
                if(closed.get()||canceled.get())return
                recognizer.align(text,clip.samples,clip.sampleRate,language,canceled)
            }catch(_:Exception){return}catch(_:LinkageError){return}
            // Cancellation is checked even if the native decoder ignored it.
            // Clip is request-owned; no playback callbacks or persistence here.
            if(!closed.get()&&!canceled.get()&&marks.isNotEmpty())
                clip.publishMarks(marks.map{SpeechAlignment.Mark(it.start()+offset,it.end()+offset,it.frame())},canceled)
        }
    }
    fun submit(text:String,clip:SupertonicNarrator.Clip,language:String,canceled:AtomicBoolean,offset:Int=0){
        synchronized(lock){
            if(closed.get()||canceled.get())return
            worker.queue.removeIf{it is Task && it.canceled.get()}
            // Keep at most two optional future clips. Playback doesn't wait on
            // this queue; the source range can remain coarse without fake word times.
            if(worker.queue.size>=2)return
            try{worker.execute(Task(text,clip,language,canceled,offset))}catch(_:RejectedExecutionException){}
        }
    }
    override fun close(){
        synchronized(lock){
            if(!closed.compareAndSet(false,true))return
            worker.queue.clear()
            // JNI teardown must not race an in-flight decode.
            worker.execute{val old=backend;backend=null;runCatching{old?.close()}}
            worker.shutdown()
        }
    }
}
