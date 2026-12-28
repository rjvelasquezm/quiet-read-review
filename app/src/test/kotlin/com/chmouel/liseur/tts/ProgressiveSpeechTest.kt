package com.chmouel.liseur.tts

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ProgressiveSpeechTest {
    @Test fun firstAudioIsAvailableBeforeWholeUtteranceAndCanBeReplayed() = runTest {
        val release = CompletableDeferred<Unit>()
        val first = byteArrayOf(1, 2)
        val last = byteArrayOf(3, 4)
        val cache = SpeechCache(
            scope = backgroundScope,
            synthesize = { _, _ -> error("should stream") },
            streamer = { _, _ -> flow {
                emit(SpeechAudio(first))
                release.await()
                emit(SpeechAudio(last))
            } },
        )
        val request = cache.claim("A heading and its continuation") as ProgressiveSpeechRequest
        val played = mutableListOf<ByteArray>()
        backgroundScope.launch { request.progressive.chunks().collect { played += it } }
        runCurrent()
        assertFalse(request.isCompleted)
        assertEquals(1, played.size)
        assertArrayEquals(first, played.single())
        request.progressive.awaitFirst()
        release.complete(Unit)
        runCurrent()
        assertArrayEquals(first + last, request.await().pcm)
        assertEquals(2, played.size)
        assertArrayEquals(last, played.last())
        val replay = request.progressive.chunks().toList()
        assertEquals(2, replay.size)
        assertArrayEquals(first, replay.first())
        assertArrayEquals(last, replay.last())
    }

    @Test fun canceledSpeculationDoesNotLeakIntoNextRequest() = runTest {
        val hold = CompletableDeferred<Unit>()
        val cache = SpeechCache(
            scope = backgroundScope,
            synthesize = { _, _ -> error("should stream") },
            streamer = { text, _ -> flow {
                emit(SpeechAudio(if (text == "old") byteArrayOf(1, 2) else byteArrayOf(3, 4)))
                if (text == "old") hold.await()
            } },
        )
        cache.prefetch("old")
        runCurrent()
        cache.restart()
        val next = cache.claim("new") as ProgressiveSpeechRequest
        runCurrent()
        assertArrayEquals(byteArrayOf(3, 4), next.await().pcm)
        assertArrayEquals(byteArrayOf(3, 4), next.progressive.chunks().toList().single())
    }

    @Test fun foregroundUncachedRequestPreemptsSpeculativeLocalInference() = runTest {
        val hold = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val cache = SpeechCache(
            scope = backgroundScope,
            synthesize = { _, _ -> error("should stream") },
            maxConcurrent = 1,
            streamer = { text, _ -> flow {
                calls += text
                if (text == "future") hold.await()
                emit(SpeechAudio(byteArrayOf(1, 2)))
            } },
        )
        cache.prefetch("future")
        runCurrent()
        assertEquals(listOf("future"), calls)
        val current = cache.claim("current")
        runCurrent()
        assertTrue("listen cannot wait for speculation", current.isCompleted)
        assertEquals(listOf("future", "current", "future"), calls)
        hold.complete(Unit)
        runCurrent()
        assertArrayEquals(byteArrayOf(1, 2), cache.claim("future").await().pcm)
    }
}
