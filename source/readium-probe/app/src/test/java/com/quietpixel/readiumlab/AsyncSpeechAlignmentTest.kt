package com.quietpixel.readiumlab

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class AsyncSpeechAlignmentTest {
    @Test fun blockedNativeDecodeDoesNotHoldPcmAndCanceledSeeksNeverPublishMarks(){
        val entered=CountDownLatch(1);val release=CountDownLatch(1);val closed=CountDownLatch(1)
        val calls=AtomicInteger()
        val align=AsyncSpeechAlignment{
            object:AsyncSpeechAlignment.AlignmentBackend{
                val owner=Thread.currentThread()
                override fun align(text:String,samples:ShortArray,rate:Int,language:String,canceled:AtomicBoolean):List<SpeechAlignment.Mark>{
                    assertSame(owner,Thread.currentThread())
                    if(calls.incrementAndGet()==1){entered.countDown();assertTrue(release.await(5,TimeUnit.SECONDS))}
                    // Deliberately ignore cancellation like a native decode which
                    // cannot be interrupted, including a nonempty stale result.
                    return listOf(SpeechAlignment.Mark(0,text.length,0))
                }
                override fun close(){assertSame(owner,Thread.currentThread());closed.countDown()}
            }
        }
        val old=SupertonicNarrator.Clip(shortArrayOf(100,200),16000)
        val stale=SupertonicNarrator.Clip(shortArrayOf(300,400),16000)
        val selected=SupertonicNarrator.Clip(shortArrayOf(500,600),16000)
        val oldCancel=AtomicBoolean(false);val staleCancel=AtomicBoolean(false)
        try{
            align.submit("old",old,"en",oldCancel)
            assertTrue(entered.await(5,TimeUnit.SECONDS))
            // PCM is immediately available to its independent producer/output.
            assertArrayEquals(shortArrayOf(100,200),old.samples)
            assertTrue(old.marks.isEmpty())
            align.submit("stale",stale,"en",staleCancel)
            oldCancel.set(true);staleCancel.set(true)
            align.submit("selected",selected,"en",AtomicBoolean(false),7)
            assertArrayEquals(shortArrayOf(500,600),selected.samples)
            release.countDown()
            val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(5)
            while(selected.marks.isEmpty()&&System.nanoTime()<deadline)Thread.sleep(5)
            assertEquals(listOf(SpeechAlignment.Mark(7,15,0)),selected.marks)
            assertTrue(old.marks.isEmpty());assertTrue(stale.marks.isEmpty())
            assertEquals(2,calls.get())
        }finally{release.countDown();align.close()}
        assertTrue(closed.await(5,TimeUnit.SECONDS))
    }
    @Test fun teardownDoesNotWaitForRunningRecognizerAndRejectsNewRequests(){
        val entered=CountDownLatch(1);val release=CountDownLatch(1);val closed=CountDownLatch(1)
        val align=AsyncSpeechAlignment{
            object:AsyncSpeechAlignment.AlignmentBackend{
                override fun align(text:String,samples:ShortArray,rate:Int,language:String,canceled:AtomicBoolean):List<SpeechAlignment.Mark>{
                    entered.countDown();assertTrue(release.await(5,TimeUnit.SECONDS));return listOf(SpeechAlignment.Mark(0,1,0))
                }
                override fun close(){closed.countDown()}
            }
        }
        val old=SupertonicNarrator.Clip(shortArrayOf(500),16000)
        val late=SupertonicNarrator.Clip(shortArrayOf(600),16000)
        try{
            align.submit("a",old,"en",AtomicBoolean(false))
            assertTrue(entered.await(5,TimeUnit.SECONDS))
            align.close() // must return while native decode is blocked; release queued behind it
            assertEquals(1L,closed.count)
            align.submit("b",late,"en",AtomicBoolean(false))
        }finally{release.countDown();align.close()}
        assertTrue(closed.await(5,TimeUnit.SECONDS))
        assertTrue(old.marks.isEmpty());assertTrue(late.marks.isEmpty())
    }
}
