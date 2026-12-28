package com.chmouel.liseur.tts

import android.app.Application
import android.media.AudioTrack
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class PcmOutputConstructionTest {
    @Test fun haltWinsWhileFirstTrackCreationIsBlocked() = runBlocking {
        val factoryEntered = CompletableDeferred<Unit>()
        val factoryProceed = CountDownLatch(1)
        val constructed = AtomicInteger()
        val first = AtomicReference<AudioTrack?>()
        val second = AtomicReference<AudioTrack?>()
        Executors.newSingleThreadExecutor().asCoroutineDispatcher().use { writer ->
            val output = AudioTrackPcmOutput(writer = writer, newTrack = {
                val n = constructed.incrementAndGet()
                if (n == 1) {
                    factoryEntered.complete(Unit)
                    check(factoryProceed.await(5, TimeUnit.SECONDS)) { "test did not release constructor" }
                }
                createSpeechTrack().also {
                    if (n == 1) first.set(it) else {
                        assertEquals(AudioTrack.STATE_UNINITIALIZED, first.get()?.state)
                        second.set(it)
                    }
                }
            })
            val stale = async { runCatching { output.playStream(emptyFlow()) } }
            try {
                withTimeout(2_000) { factoryEntered.await() }
                // A dedicated stop caller protects this test against a regression deadlock;
                // no further constructor progress is allowed until halt has returned.
                val halted = async(Dispatchers.Default) { output.halt() }
                assertNull(withTimeout(1_000) { halted.await() })
                factoryProceed.countDown()
                val failure = withTimeout(2_000) { stale.await() }.exceptionOrNull()
                assertTrue("obsolete track must not play", failure is CancellationException)
                assertEquals(AudioTrack.STATE_UNINITIALIZED, first.get()?.state)
                withTimeout(2_000) { output.playStream(emptyFlow()) }
                assertEquals(2, constructed.get())
                assertNotSame(first.get(), second.get())
                assertEquals(AudioTrack.STATE_INITIALIZED, second.get()?.state)
                assertEquals(0, output.halt())
            } finally {
                factoryProceed.countDown()
                stale.join()
                output.release()
            }
            assertEquals(AudioTrack.STATE_UNINITIALIZED, second.get()?.state)
        }
    }
}
