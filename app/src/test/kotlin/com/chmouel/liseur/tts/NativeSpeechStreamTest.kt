package com.chmouel.liseur.tts

import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test

class NativeSpeechStreamTest {
    @Test fun blockedReadLeavesCallerResponsiveAndAbortsBeforeClosing() = runBlocking {
        val caller = Thread.currentThread()
        val entered = CompletableDeferred<Thread>()
        val released = CountDownLatch(1)
        val aborted = AtomicInteger()
        val closed = AtomicInteger()
        val read = object : NativeSpeechReader<Int> {
            override fun readNext(): Int? {
                entered.complete(Thread.currentThread())
                check(released.await(5, TimeUnit.SECONDS)) { "read timed out before abort" }
                return 42 // deliberately stale PCM after abort; it must never be emitted.
            }
            override fun cancel() { aborted.incrementAndGet(); released.countDown() }
            override fun close() { closed.incrementAndGet() }
        }
        val heard = mutableListOf<Int>()
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            nativeSpeechFlow<Int> { pullNativeSpeech({ read }, { error("already opened") }) { emit(it) } }
                .toList(heard)
        }
        try {
            assertNotSame(caller, withTimeout(2_000) { entered.await() })
            withTimeout(2_000) { job.cancelAndJoin() }
            assertEquals(1, aborted.get())
            assertEquals(1, closed.get())
            assertTrue(heard.isEmpty())
        } finally {
            released.countDown()
            job.cancelAndJoin()
        }
    }

    @Test fun blockedOpenUsesEngineAbortAndClosesLateHandleWithoutReading() = runBlocking {
        val caller = Thread.currentThread()
        val entered = CompletableDeferred<Thread>()
        val released = CountDownLatch(1)
        val openAborts = AtomicInteger()
        val streamAborts = AtomicInteger()
        val closed = AtomicInteger()
        val reads = AtomicInteger()
        val stream = object : NativeSpeechReader<Int> {
            override fun readNext(): Int? { reads.incrementAndGet(); return null }
            override fun cancel() { streamAborts.incrementAndGet() }
            override fun close() { closed.incrementAndGet() }
        }
        val job = launch(start = CoroutineStart.UNDISPATCHED) {
            nativeSpeechFlow<Int> {
                pullNativeSpeech(open = {
                    entered.complete(Thread.currentThread())
                    check(released.await(5, TimeUnit.SECONDS)) { "open timed out before abort" }
                    stream
                }, cancelOpening = { openAborts.incrementAndGet(); released.countDown() }) { emit(it) }
            }.collect { error("cancelled stream emitted") }
        }
        try {
            assertNotSame(caller, withTimeout(2_000) { entered.await() })
            withTimeout(2_000) { job.cancelAndJoin() }
            assertEquals(1, openAborts.get())
            assertEquals(0, streamAborts.get())
            assertEquals(1, closed.get())
            assertEquals(0, reads.get())
        } finally {
            released.countDown()
            job.cancelAndJoin()
        }
    }

    @Test fun nativeProducerCannotRunUnboundedAheadOfCollector() = runBlocking {
        val reads = AtomicInteger()
        val thirdRead = CompletableDeferred<Unit>()
        val releaseCollector = CompletableDeferred<Unit>()
        val closed = AtomicInteger()
        val stream = object : NativeSpeechReader<Int> {
            override fun readNext(): Int? {
                val next = reads.incrementAndGet()
                if (next == 3) thirdRead.complete(Unit)
                return next.takeIf { it <= 10 }
            }
            override fun cancel() { }
            override fun close() { closed.incrementAndGet() }
        }
        val heard = mutableListOf<Int>()
        val job = launch {
            nativeSpeechFlow<Int> { pullNativeSpeech({ stream }, {}) { emit(it) } }
                .collect {
                    heard += it
                    if (it == 1) releaseCollector.await()
                }
        }
        try {
            withTimeout(2_000) { thirdRead.await() }
            delay(30)
            assertEquals("one buffered chunk and one pending send", 3, reads.get())
            releaseCollector.complete(Unit)
            withTimeout(2_000) { job.join() }
            assertEquals((1..10).toList(), heard)
            assertEquals(1, closed.get())
        } finally {
            releaseCollector.complete(Unit)
            job.cancelAndJoin()
        }
    }
}
