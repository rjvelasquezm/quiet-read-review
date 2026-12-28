package com.chmouel.liseur.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PendingHitPriorityTest {
    @Test fun skippedPredecessorCannotBlockPendingHitAndLaterAudioStaysCached() = runTest {
        val blocked = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val cache = SpeechCache(
            scope = backgroundScope,
            synthesize = { _, _ -> error("must stream") },
            maxConcurrent = 1,
            streamer = { text, _ -> flow {
                calls += text
                if (text == "skipped") blocked.await()
                emit(SpeechAudio(byteArrayOf(text.length.toByte(), 0)))
            } },
        )
        cache.prefetch("skipped")
        cache.prefetch("target")
        cache.prefetch("following")
        runCurrent()
        assertEquals(listOf("skipped"), calls)
        val target = cache.claim("target")
        runCurrent()
        assertTrue("foreground cached hit must outlive skipped predecessor", target.isCompleted)
        assertArrayEquals(byteArrayOf(6, 0), target.await().pcm)
        assertEquals(listOf("skipped", "target", "following"), calls)
        assertArrayEquals(byteArrayOf(9, 0), cache.claim("following").await().pcm)
        assertEquals(3, cache.requestsMade)
    }

    @Test fun sequentialClaimDoesNotCancelUsefulPendingLookahead() = runTest {
        val release = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val cache = SpeechCache(
            scope = backgroundScope,
            synthesize = { _, _ -> error("must stream") },
            maxConcurrent = 1,
            streamer = { text, _ -> flow {
                calls += text
                if (text == "first") release.await()
                emit(SpeechAudio(byteArrayOf(1, 0)))
            } },
        )
        cache.prefetch("first")
        cache.prefetch("second")
        runCurrent()
        val first = cache.claim("first")
        assertFalse(first.isCompleted)
        release.complete(Unit)
        runCurrent()
        assertArrayEquals(byteArrayOf(1, 0), first.await().pcm)
        assertArrayEquals(byteArrayOf(1, 0), cache.claim("second").await().pcm)
        assertEquals(listOf("first", "second"), calls)
        assertEquals(2, cache.requestsMade)
    }
}
