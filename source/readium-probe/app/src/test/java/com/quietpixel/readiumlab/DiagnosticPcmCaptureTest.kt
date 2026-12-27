package com.quietpixel.readiumlab

import android.util.Base64
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Verify only the diagnostic oracle, not Android hardware or audibility. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class DiagnosticPcmCaptureTest{
    private class Fake:LocalPcmOutput{
        var frames=0L
        var live=false
        var maximumWrite=Int.MAX_VALUE
        override fun fitShortClip(frames:Int){}
        override fun write(data:ShortArray,offset:Int,count:Int)=minOf(maximumWrite,count)
        override fun play(){live=true}
        override val playing get()=live
        override val head get()=frames
        override fun pause(){live=false}
        override fun release(){live=false}
    }
    @Test fun ignoresSilenceAndQueuedSpeechUntilNonzeroFrameReallyCrossesHead(){
        var clock=10L
        val fake=Fake()
        DiagnosticPcmCapture({clock},LocalPcmOutputFactory{fake}).use{tap->
            val before=tap.mark()
            val output=tap.factory.create(24000)
            fake.maximumWrite=5
            assertEquals(5,output.write(shortArrayOf(0,0,100,512,1234,4321),0,6))
            output.play()
            assertNull(tap.firstFreshSignal(before))
            fake.frames=3
            assertEquals(3L,output.head)
            assertNull("First loud sample has not crossed the head",tap.firstFreshSignal(before))
            clock=20;fake.frames=4;output.head
            val proof=tap.firstFreshSignal(before)!!
            assertEquals(3L,proof.firstNonzeroFrame!!)
            assertEquals(20L,proof.firstSignalMs!!)
            assertTrue(tap.advancedAfter(before))
            val excerpt=tap.digitalExcerpts().getJSONObject(0)
            assertEquals(4,excerpt.getInt("headConfirmedSamples"))
            val bytes=Base64.decode(excerpt.getString("wavBase64"),Base64.NO_WRAP)
            assertEquals(44+4*2,bytes.size)
            val wav=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            assertEquals(8,wav.getInt(40))
            assertEquals(512.toShort(),wav.getShort(50))
            // queued/unaccepted final two samples were never serialized.
            assertFalse(tap.quiet());output.pause();assertTrue(tap.quiet())
        }
    }
    @Test fun earlierStreamCannotSatisfyFreshStartAndOldLiveStreamIsDetected(){
        var clock=10L
        val fakes=mutableListOf<Fake>()
        DiagnosticPcmCapture({clock},LocalPcmOutputFactory{Fake().also{fakes.add(it)}}).use{tap->
            val old=tap.factory.create(24000);old.write(shortArrayOf(1024,1024),0,2);old.play()
            fakes[0].frames=1;old.head
            val seek=tap.mark()
            fakes[0].frames=2;old.head
            assertNull(tap.firstFreshSignal(seek))
            assertTrue(tap.advancedAfter(seek))
            assertFalse(tap.oldStreamsStopped(seek))
            clock=30L
            val fresh=tap.factory.create(24000);fresh.write(shortArrayOf(1024),0,1);fresh.play()
            fakes[1].frames=1;fresh.head
            assertEquals(2,tap.firstFreshSignal(seek)!!.id)
            assertFalse(tap.oldStreamsStopped(seek))
            old.release();assertTrue(tap.oldStreamsStopped(seek))
            fresh.pause();assertTrue(tap.quiet())
            val paused=tap.mark()
            assertFalse(tap.advancedAfter(paused))
        }
    }
}
