package com.chmouel.liseur.tts

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class StartupPrefillTest {
    private val title = "The last ferry."
    private val body = "When the light went out, nobody moved, because the harbor master had already warned us not to cross the gangway in the dark."
    private fun pcmFrames(frames: Int) = SpeechAudio(ByteArray(frames * 2))

    // Exact physical Pixel log relative to the first Listen tap:
    // begin title +497ms, first PCM +3168, title complete +3208;
    // next synth begins +3212, its first PCM +5785;
    // title head first +3296, end +4984; next head first +5834.
    private fun TestScope.cache(
        firstText: String = title, firstSynth: Long = 2671,
        firstAfterChunk: Long = 40, nextFirstChunk: Long = 2573,
    ): SpeechCache = SpeechCache(
        scope = backgroundScope,
        synthesize = { _, _ -> error("must stream") },
        maxConcurrent = 1,
        nowMillis = { testScheduler.currentTime },
        streamer = { text, _ -> flow {
            if (text == firstText) {
                delay(firstSynth)
                emit(pcmFrames(40800))
                delay(firstAfterChunk)
            } else {
                delay(4 + nextFirstChunk)
                emit(pcmFrames(61800))
            }
        } },
    )
    private fun TestScope.cursor(cache: SpeechCache, first: String = title, next: String? = body) =
        UtterancePrefetcher<Int>(scope = backgroundScope, cache = cache, cursorAt = {
            val items = listOfNotNull(UtteranceText(first, null), next?.let { UtteranceText(it, first) }).iterator()
            UtteranceCursor { if (items.hasNext()) items.next() else null }
        })

    private data class Timing(val start: Long, val gap: Long, val requests: Int)
    private suspend fun TestScope.scenario(
        prefill: Boolean, speed: Float = 1f, warm: Boolean = false,
        firstSynth: Long = 2671, next: String = body, first: String = title,
    ): Timing {
        val at = testScheduler.currentTime
        val cache = cache(firstText = first, firstSynth = firstSynth)
        val cursor = cursor(cache, first, next)
        val policy = StartupPrefill({ testScheduler.currentTime }, { speed }, AtomicBoolean(warm))
        // Conservatively arm at tap; production arm is after viewport capture.
        policy.arm(policy.deadlineFor(true))
        delay(497)
        val current = cache.claim(first) as ProgressiveSpeechRequest
        cursor.onUtterance(first, null, 1)
        current.progressive.awaitFirst()
        if (prefill) policy.beforeOutput(first, current,
            { text -> cursor.followingFirstChunkPending(1, text) },
            { text, budget -> cursor.awaitFollowingFirstChunk(1, text, budget) })
        delay(128)
        val start = testScheduler.currentTime - at
        delay((1688 / speed).toLong())
        val end = testScheduler.currentTime
        val following = cache.claim(next) as ProgressiveSpeechRequest
        following.progressive.awaitFirst()
        delay(49)
        val result = Timing(start, testScheduler.currentTime - end, cache.requestsMade)
        cursor.close()
        return result
    }

    @Test fun physicalTraceHandoffBecomesOnlyNormalOutputScheduling() = runTest {
        val immediate = scenario(false)
        assertEquals(Timing(3296, 850, 2), immediate)
        val prefilled = scenario(true)
        assertEquals(Timing(4336, 49, 2), prefilled)
        assertTrue(prefilled.start < 5000 && prefilled.gap < 100)
    }

    @Test fun fasterPlaybackCompensatesForShorterHeadingWallTime() = runTest {
        val result = scenario(true, speed = 1.5f)
        assertTrue("start still under cold budget: $result", result.start < 5000)
        assertTrue("no artificial starvation on modeled trace: $result", result.gap < 100)
        assertEquals(2, result.requests)
    }

    @Test fun warmBudgetCannotAddWaitToAlreadySlowNativeRequest() = runTest {
        val baseline = scenario(false, warm = true)
        val gated = scenario(true, warm = true)
        assertEquals("already exhausted budget; do not worsen baseline", baseline, gated)
        val warmed = scenario(true, warm = true, firstSynth = 900)
        assertTrue(warmed.start <= 3000)
        assertEquals(2, warmed.requests)
    }

    @Test fun noExtraWaitOnLongFirstOrShortFollowing() = runTest {
        val shortNext = "By morning, the ferry was gone."
        assertEquals(scenario(false, next=shortNext), scenario(true, next=shortNext))
        val normal = "A long ordinary passage is the first sentence, not a short low-duration title."
        assertEquals(scenario(false, first=normal), scenario(true, first=normal))
    }

    @Test fun absentFollowingNeverStartsExtraSynthesis() = runTest {
        val cache = cache()
        val cursor = cursor(cache, next = null)
        val policy = StartupPrefill({ testScheduler.currentTime }, { 1f }, AtomicBoolean(false))
        policy.arm(policy.deadlineFor(true))
        val current = cache.claim(title) as ProgressiveSpeechRequest
        cursor.onUtterance(title, null, 1)
        current.progressive.awaitFirst()
        policy.beforeOutput(title, current,
            { text -> cursor.followingFirstChunkPending(1, text) },
            { _, _ -> error("must not wait for absent following") })
        assertEquals(2671L, testScheduler.currentTime)
        assertEquals(1, cache.requestsMade)
        cursor.close()
    }

    @Test fun cancellingAdmissionDoesNotCancelLookaheadOrRearmOnResume() = runTest {
        val cache = cache()
        val cursor = cursor(cache)
        val policy = StartupPrefill({ testScheduler.currentTime }, { 1f }, AtomicBoolean(false))
        policy.arm(policy.deadlineFor(true))
        val current = cache.claim(title) as ProgressiveSpeechRequest
        cursor.onUtterance(title, null, 1)
        current.progressive.awaitFirst()
        val waiter = launch { policy.beforeOutput(title, current,
            { text -> cursor.followingFirstChunkPending(1, text) },
            { text, budget -> cursor.awaitFollowingFirstChunk(1, text, budget) }) }
        runCurrent()
        advanceTimeBy(300)
        waiter.cancelAndJoin()
        val resumedAt = testScheduler.currentTime
        policy.beforeOutput(title, current, { error("must not rearm") }, { _, _ -> error("must not rearm") })
        assertEquals(resumedAt, testScheduler.currentTime)
        val following = cache.claim(body) as ProgressiveSpeechRequest
        following.progressive.awaitFirst()
        assertEquals(5288L, testScheduler.currentTime)
        assertEquals(2, cache.requestsMade)
        cursor.close()
    }

    @Test fun generationRestartDropsObsoleteWaitImmediately() = runTest {
        val cache = cache()
        val cursor = cursor(cache)
        val current = cache.claim(title) as ProgressiveSpeechRequest
        cursor.onUtterance(title, null, 1)
        current.progressive.awaitFirst()
        var result: Boolean? = null
        val waiter = launch { result = cursor.awaitFollowingFirstChunk(1, title, 2800) }
        runCurrent()
        advanceTimeBy(100)
        cursor.suspend()
        runCurrent()
        assertTrue(waiter.isCompleted)
        assertEquals(false, result)
        assertEquals(2771L, testScheduler.currentTime)
        assertEquals(2, cache.requestsMade)
    }

    @Test fun alreadyBufferedNextHasNoCompletionGraceOrDelay() = runTest {
        val cache = cache(firstAfterChunk=0, nextFirstChunk=0)
        val cursor = cursor(cache)
        val policy = StartupPrefill({ testScheduler.currentTime }, { 1f }, AtomicBoolean(false))
        policy.arm(policy.deadlineFor(true))
        val current = cache.claim(title) as ProgressiveSpeechRequest
        cursor.onUtterance(title, null, 1)
        current.progressive.awaitFirst()
        delay(10)
        val at = testScheduler.currentTime
        policy.beforeOutput(title, current, { t -> cursor.followingFirstChunkPending(1,t) },
            { _, _ -> error("next first PCM already exists") })
        assertEquals(at, testScheduler.currentTime)
        cursor.close()
    }
}
