package com.quietpixel.readiumlab

import android.media.AudioTrack
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class AndroidAudioStreamRuntimeTest {
    @Test fun shortClipRequiresThresholdAtOrBelowItsRealFrames(){
        var threshold=22050
        val frames=shortArrayOf(1,2,3,4,5)
        AndroidAudioStream.requireStartThreshold(frames.size,{threshold},{requested->threshold=requested;threshold})
        assertEquals(frames.size,threshold)
        val pump=PcmStreamPump(frames,100)
        pump.pump{_,_,n->n}
        assertFalse(pump.observe(0))
        // Fake sink cannot drain before its threshold; once enough real frames queued it can.
        val drained=if(pump.queued()>=threshold)frames.size.toLong() else 0L
        assertTrue(pump.observe(drained))
    }
    @Test fun refusedOrRouteChangedThresholdFailsExplicitlyBeforePretendingToRead(){
        val pump=PcmStreamPump(shortArrayOf(1,2),100)
        pump.pump{_,_,n->n};assertFalse(pump.observe(0))
        val failure=runCatching{AndroidAudioStream.requireStartThreshold(2,{4096},{4096})}.exceptionOrNull()
        assertTrue(failure is IllegalStateException)
        assertTrue(failure!!.message!!.contains("startup threshold"))
        val changed=runCatching{AndroidAudioStream.requireStartThreshold(2,{4096},{2})}.exceptionOrNull()
        assertTrue(changed is IllegalStateException)
        assertFalse(pump.observe(0))
    }
    @Test fun productionPcmAdapterUsesRealFrameworkStreamingTrack(){
        val output=AndroidPcmOutputFactory.create(44100)
        try{
            val pcm=ShortArray(4410){1000}
            // Robolectric head follows queued bytes and does not model startup threshold.
            // Threshold policy is tested separately; this only checks API delegation.
            val queued=output.write(pcm,0,pcm.size)
            assertTrue(queued in 0..pcm.size)
            output.play()
            assertTrue(output.playing)
            assertTrue(output.head>=0)
            output.pause()
            assertFalse(output.playing)
        }finally{output.release()}
    }
    @Test fun realAndroidApiStreamCanPrimeBeforePlayWithoutStaticStateTrap(){
        val track=AndroidAudioStream.create(44100)
        try {
            assertEquals(AudioTrack.STATE_INITIALIZED,track.state)
            assertEquals(44100,track.sampleRate)
            val frame=ShortArray(4410){if(it%100<50)1000 else -1000}
            val pump=PcmStreamPump(frame,4410)
            pump.pump{data,offset,count->track.write(data,offset,count,AudioTrack.WRITE_NON_BLOCKING)}
            assertTrue(pump.queued() in 0..frame.size)
            track.play()
            assertEquals(AudioTrack.PLAYSTATE_PLAYING,track.playState)
            assertFalse(pump.observe(0)) // Enqueueing is not evidence of audible playback.
            track.pause()
            assertEquals(AudioTrack.PLAYSTATE_PAUSED,track.playState)
        }finally{track.release()}
    }
}
