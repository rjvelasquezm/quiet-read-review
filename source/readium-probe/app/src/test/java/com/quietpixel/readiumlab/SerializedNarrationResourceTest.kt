package com.quietpixel.readiumlab

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

class SerializedNarrationResourceTest {
    private class Resource(private val closed:CountDownLatch):AutoCloseable{
        val thread=Thread.currentThread().id
        override fun close(){assertEquals(thread,Thread.currentThread().id);closed.countDown()}
    }
    @Test fun twoSeeksReuseOneResourceOnSameNativeWorkerAndCloseThere(){
        val creates=AtomicInteger();val closed=CountDownLatch(1)
        val warm=SerializedNarrationResource(create={creates.incrementAndGet();Resource(closed)})
        try{
            val first=warm.use(AtomicBoolean(false)){it.thread}
            val second=warm.use(AtomicBoolean(false)){assertEquals(it.thread,Thread.currentThread().id);it.thread}
            assertNotNull(first);assertEquals(first,second);assertEquals(1,creates.get())
        }finally{warm.close()}
        assertTrue(closed.await(5,TimeUnit.SECONDS))
        assertNull(warm.use(AtomicBoolean(false)){it.thread})
    }
    @Test fun canceledPriorSeekCannotInitializeOrEnterNativeRuntime(){
        val creates=AtomicInteger();val called=AtomicInteger();val closed=CountDownLatch(1)
        val warm=SerializedNarrationResource(create={creates.incrementAndGet();Resource(closed)})
        try{
            assertNull(warm.use(AtomicBoolean(true)){called.incrementAndGet()})
            assertEquals(0,creates.get());assertEquals(0,called.get())
            assertEquals(1,warm.use(AtomicBoolean(false)){called.incrementAndGet()})
            assertEquals(1,creates.get())
        }finally{warm.close()}
        assertTrue(closed.await(5,TimeUnit.SECONDS))
    }
    @Test fun queuedCanceledRequestIsDiscardedAndNextLiveSeekCanUseSameWarmVoice(){
        val called=AtomicInteger();val creates=AtomicInteger();val entered=CountDownLatch(1);val released=CountDownLatch(1);val closed=CountDownLatch(1)
        val warm=SerializedNarrationResource(create={creates.incrementAndGet();Resource(closed)})
        val callers=Executors.newFixedThreadPool(2)
        try{
            val old=callers.submit<Int?>{warm.use(AtomicBoolean(false)){entered.countDown();released.await(5,TimeUnit.SECONDS);1}}
            assertTrue(entered.await(5,TimeUnit.SECONDS))
            val canceled=AtomicBoolean(false)
            val pending=callers.submit<Int?>{warm.use(canceled){called.incrementAndGet()}}
            canceled.set(true);released.countDown()
            assertEquals(1,old.get(5,TimeUnit.SECONDS));assertNull(pending.get(5,TimeUnit.SECONDS))
            assertEquals(2,warm.use(AtomicBoolean(false)){2})
            assertEquals(1,creates.get());assertEquals(0,called.get())
        }finally{released.countDown();callers.shutdownNow();warm.close()}
        assertTrue(closed.await(5,TimeUnit.SECONDS))
    }
    @Test fun rapidCanceledPrewarmAndSeeksShareOnlyNecessaryNativeInitialization(){
        val constructing=CountDownLatch(1);val allow=CountDownLatch(1);val closed=CountDownLatch(1)
        val creates=AtomicInteger();val speculativeCalls=AtomicInteger()
        val voice=SerializedNarrationResource(create={
            creates.incrementAndGet();constructing.countDown();assertTrue(allow.await(5,TimeUnit.SECONDS));Resource(closed)
        })
        val callers=Executors.newFixedThreadPool(5)
        val prewarm=AtomicBoolean(false)
        try{
            val warming=callers.submit<Int?>{voice.use(prewarm){speculativeCalls.incrementAndGet()}}
            assertTrue(constructing.await(3,TimeUnit.SECONDS))
            prewarm.set(true) // pause while native initialization is underway
            val paused=AtomicBoolean(false);val sought=AtomicBoolean(false)
            val old=callers.submit<Int?>{voice.use(paused){speculativeCalls.incrementAndGet()}}
            paused.set(true)
            val oldSeek=callers.submit<Int?>{voice.use(sought){speculativeCalls.incrementAndGet()}}
            sought.set(true)
            val selected=callers.submit<Int?>{voice.use(AtomicBoolean(false)){42}}
            allow.countDown()
            assertNull(warming.get(5,TimeUnit.SECONDS));assertNull(old.get(5,TimeUnit.SECONDS))
            assertNull(oldSeek.get(5,TimeUnit.SECONDS));assertEquals(42,selected.get(5,TimeUnit.SECONDS))
            assertEquals(1,creates.get());assertEquals(0,speculativeCalls.get())
        }finally{allow.countDown();callers.shutdownNow();voice.close()}
        assertTrue(closed.await(5,TimeUnit.SECONDS))
    }

}
