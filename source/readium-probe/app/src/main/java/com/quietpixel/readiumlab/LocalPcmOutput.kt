package com.quietpixel.readiumlab

import android.media.AudioTrack

/** Narrow output boundary; all production writes/head observations still use
 * Android AudioTrack and AndroidAudioStream's checked threshold/rate. */
internal interface LocalPcmOutput{
    fun fitShortClip(frames:Int)
    fun write(data:ShortArray,offset:Int,count:Int):Int
    fun play()
    val playing:Boolean
    val head:Long
    val underruns:Int get()=0
    fun pause()
    fun release()
}
internal fun interface LocalPcmOutputFactory{
    fun create(rate:Int):LocalPcmOutput
}
internal object AndroidPcmOutputFactory:LocalPcmOutputFactory{
    override fun create(rate:Int):LocalPcmOutput{
        val track=AndroidAudioStream.create(rate)
        return object:LocalPcmOutput{
            override fun fitShortClip(frames:Int)=AndroidAudioStream.fitShortClip(track,frames)
            override fun write(data:ShortArray,offset:Int,count:Int)=track.write(data,offset,count,AudioTrack.WRITE_NON_BLOCKING)
            override fun play()=track.play()
            override val playing:Boolean get()=track.playState==AudioTrack.PLAYSTATE_PLAYING
            override val head:Long get()=Integer.toUnsignedLong(track.playbackHeadPosition)
            override val underruns:Int get()=track.underrunCount
            override fun pause()=track.pause()
            override fun release()=track.release()
        }
    }
}

/** Synthetic debug diagnostics only. A separately verified fixture edition
 * must match before any instrumentation wrapper can receive PCM. */
internal object LocalPcmOutputDiagnostics {
    @Volatile var debugBookId:String?=null
    @Volatile var debugFactory:LocalPcmOutputFactory?=null
    fun factory(bookId:String?):LocalPcmOutputFactory=
        if(BuildConfig.DEBUG&&bookId!=null&&bookId==debugBookId)debugFactory?:AndroidPcmOutputFactory
        else AndroidPcmOutputFactory
}
