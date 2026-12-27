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
}
