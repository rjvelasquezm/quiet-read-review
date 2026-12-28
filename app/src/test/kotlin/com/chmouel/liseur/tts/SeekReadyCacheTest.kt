package com.chmouel.liseur.tts

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.*
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SeekReadyCacheTest {
    private fun audio(byte: Byte = 1) = SpeechAudio(ByteArray(4) { byte })
    private fun cursor(vararg text: String): UtteranceCursor {
        val queue = ArrayDeque(text.map { UtteranceText(it, null) })
        return UtteranceCursor { queue.removeFirstOrNull() }
    }

    private class Fake {
        val calls = mutableListOf<String>()
        val cancelled = mutableListOf<String>()
        val gates = mutableMapOf<String, CompletableDeferred<SpeechAudio>>()
        fun gate(text: String) = gates.getOrPut(text) { CompletableDeferred() }
        fun stream(text: String, instructions: String?) = flow {
            calls += text
            try { emit(gate(text).await()) }
            catch (e: CancellationException) { cancelled += text; throw e }
        }
    }
    private fun TestScope.cache(fake: Fake, maxBytes: Long = 16): SpeechCache =
        SpeechCache(backgroundScope, { _, _ -> error("stream only") }, maxConcurrent = 1,
            maxBytes = maxBytes, nowMillis = { currentTime }, configurationIdentity = "voice1", streamer = fake::stream)

    @Test fun readyTargetSurvivesBothResetsAndCancelsPending() = runTest {
        val f = Fake()
        val c = cache(f)
        val pref = UtterancePrefetcher(backgroundScope, c, { place: String ->
            if (place == "old") cursor("old", "skipped", "target", "pending")
            else cursor("target", "next")
        })
        f.gate("skipped").complete(audio(1))
        f.gate("target").complete(audio(2))
        pref.onUtterance("old", null, "old"); runCurrent()
        assertEquals(listOf("skipped", "target", "pending"), f.calls)
        pref.suspend(keepReadyLocal = true); runCurrent()
        assertTrue("old native work still running", "pending" in f.cancelled)
        assertEquals(8L, c.cachedBytes)
        pref.resume()
        pref.onUtterance("target", null, "new"); runCurrent()
        val wanted = c.claim("target"); runCurrent()
        assertTrue(wanted.isCompleted)
        assertArrayEquals(audio(2).pcm, wanted.await().pcm)
        assertEquals(1, f.calls.count { it == "target" })
        assertEquals(0L, c.cachedBytes)
        pref.close(); runCurrent()
        assertEquals(0L, c.cachedBytes)
    }

    @Test fun arbitraryMissDropsReadyOldWindowButNeverDelaysForeground() = runTest {
        val f = Fake()
        val c = cache(f, maxBytes = 8)
        f.gate("old-ready").complete(audio())
        c.prefetch("old-ready"); c.prefetch("old-pending"); runCurrent()
        c.restart(keepReadyLocal = true); runCurrent()
        assertEquals(4L, c.cachedBytes)
        val target = c.claim("new")
        runCurrent()
        assertEquals("new", f.calls.last())
        assertEquals(0L, c.cachedBytes)
        f.gate("new").complete(audio(3)); runCurrent()
        assertArrayEquals(audio(3).pcm, target.await().pcm)
    }

    @Test fun voiceSwapAndCloseNeverRetainReady() = runTest {
        val f = Fake()
        val c = cache(f)
        f.gate("target").complete(audio())
        c.prefetch("target"); runCurrent()
        c.restart(keepReadyLocal = true)
        assertEquals(4L, c.cachedBytes)
        c.swap({ _, _ -> error("stream only") }, "voice2", f::stream)
        assertEquals(0L, c.cachedBytes)
        c.prefetch("target"); runCurrent()
        assertEquals(4L, c.cachedBytes)
        c.restart()
        assertEquals(0L, c.cachedBytes)
    }

    @Test fun translationAndContextReadyCannotCrossLocalSeek() = runTest {
        val f = Fake()
        val c = cache(f)
        val contextKey = SpeechKey("context", contextIdentity = "ctx")
        val translatedKey = SpeechKey("translation", translationIdentity = "tr")
        f.gate("context").complete(audio())
        f.gate("translation").complete(audio())
        c.prefetch(contextKey); runCurrent()
        assertEquals(4L, c.cachedBytes)
        c.restart(keepReadyLocal = true); assertEquals(0L, c.cachedBytes)
        c.prefetch(translatedKey); runCurrent()
        assertEquals(4L, c.cachedBytes)
        c.restart(keepReadyLocal = true); assertEquals(0L, c.cachedBytes)
    }

    @Test fun secondSeekStillOnlyRetainsCompletedBytesInsideBudget() = runTest {
        val f = Fake()
        val c = cache(f, maxBytes = 8)
        f.gate("one").complete(audio(1))
        f.gate("two").complete(audio(2))
        c.prefetch("one"); c.prefetch("two"); runCurrent()
        c.restart(keepReadyLocal = true)
        c.restart(keepReadyLocal = true)
        assertEquals(8L, c.cachedBytes)
        assertArrayEquals(audio(2).pcm, c.claim("two").await().pcm)
        assertEquals(0L, c.cachedBytes)
        assertEquals(1, f.calls.count { it == "two" })
    }

    @Test fun currentClaimBeforeCursorRestartRemainsOwnedAndLaterReadyClipSurvives() = runTest {
        val f = Fake()
        val c = cache(f)
        f.gate("target").complete(audio(1))
        f.gate("following").complete(audio(2))
        c.prefetch("target"); c.prefetch("following"); runCurrent()
        c.restart(keepReadyLocal = true)
        val target = c.claim("target")
        c.restart(keepReadyLocal = true)
        assertArrayEquals(audio(1).pcm, target.await().pcm)
        assertArrayEquals(audio(2).pcm, c.claim("following").await().pcm)
        assertEquals(listOf("target", "following"), f.calls)
    }
}

