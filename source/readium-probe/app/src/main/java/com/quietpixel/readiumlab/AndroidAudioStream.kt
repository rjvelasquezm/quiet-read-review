package com.quietpixel.readiumlab

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.os.Build

/** One bounded device stream, exact rate from the actual voice engine. */
internal object AndroidAudioStream {
    /** AudioTrack may initially require a buffer's worth of PCM before even starting.
     * A genuinely short utterance can never fill that buffer. Lower the threshold to the
     * actual clip, not synthetic padding (which could contaminate playback evidence). */
    internal fun requireStartThreshold(frames:Int,current:()->Int,adjust:(Int)->Int){
        require(frames>0)
        val before=current()
        check(before>0){"Android audio returned an invalid startup threshold."}
        if(before<=frames)return
        val actual=adjust(frames)
        val verified=current()
        check(actual in 1..frames&&verified in 1..frames){"Android audio startup threshold exceeds this short utterance."}
    }
    fun fitShortClip(track:AudioTrack,frameCount:Int){
        if(Build.VERSION.SDK_INT>=31)
            requireStartThreshold(frameCount,{track.startThresholdInFrames},{track.setStartThresholdInFrames(it)})
    }
    fun create(sampleRate:Int):AudioTrack{
        require(sampleRate in 8000..96000)
        val minBytes=AudioTrack.getMinBufferSize(sampleRate,AudioFormat.CHANNEL_OUT_MONO,AudioFormat.ENCODING_PCM_16BIT)
        check(minBytes>0&&minBytes<=2*1024*1024){"Android rejected this audio format."}
        // Reserve one full second of additional speech against a busy WebView/main looper.
        val bufferBytes=maxOf(minBytes*2,sampleRate*2).let{(it+1) and -2}
        val track=AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).setAllowedCapturePolicy(AudioAttributes.ALLOW_CAPTURE_BY_SYSTEM).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STREAM).setBufferSizeInBytes(bufferBytes).build()
        if(track.state!=AudioTrack.STATE_INITIALIZED){
            runCatching{track.release()};error("Android audio stream could not initialize.")
        }
        return track
    }
}
