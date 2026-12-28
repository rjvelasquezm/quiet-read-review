package com.chmouel.liseur.tts

import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

/** A one-shot, bounded hedge before the first *short* streamed utterance.
 *
 * Physical Pixel trace: title 40800 frames (~1700ms), next native chunk took
 * 2573ms; measured handoff was 850ms. Hold ~1000ms before first audio when the
 * next expensive utterance is already queued, reducing that trace's gap
 * without waiting for the whole body. Faster playback spends less title
 * audio wall time, so the hedge grows with that lost time.
 *
 * Deadline begins at playback landing entry. Reserve 700ms for the upstream
 * UI/viewport path and actual AudioTrack startup. This is a budget, not a
 * guarantee that an already-slow seek or native synthesis meets latency.
 */
internal class StartupPrefill(
    private val now: () -> Long,
    private val speed: () -> Float = { 1f },
    private val localOutputSeen: AtomicBoolean = processLocalOutputSeen,
) {
    private var armedUntil: Long? = null

    fun deadlineFor(play: Boolean): Long? = if (play) {
        now() + if (localOutputSeen.get()) WARM_LANDING_BUDGET_MS else COLD_LANDING_BUDGET_MS
    } else null

    fun arm(deadline: Long?) { armedUntil = deadline }
    fun cancel() { armedUntil = null }

    suspend fun beforeOutput(
        text: String,
        audio: Deferred<SpeechAudio>?,
        followingPending: (String) -> Boolean,
        awaitFollowing: suspend (String, Long) -> Boolean,
    ): Boolean {
        val deadline = armedUntil
        armedUntil = null // one-shot; pauses/resumes do not rearm
        if (audio !is ProgressiveSpeechRequest) return false
        localOutputSeen.set(true)
        if (deadline == null || text.length > SHORT_TEXT_CHARS || text.isBlank()) return false
        // No grace for a normal or already buffered passage, missing lookahead,
        // or wrong cursor. The permit stays with the existing cache request.
        if (!followingPending(text)) return false
        fun remaining() = (deadline - now()).coerceAtLeast(0)
        val finishGrace = minOf(remaining(), SHORT_COMPLETION_GRACE_MS)
        if (finishGrace <= 0) return false
        val completed = withTimeoutOrNull(finishGrace) {
            try { audio.await() }
            catch (e: CancellationException) {
                currentCoroutineContext().ensureActive()
                null
            }
            catch (_: Exception) { null }
        } ?: return true // completion grace may have suspended
        val clipMillis = completed.frames * 1000L / SpeechAudio.SAMPLE_RATE
        if (clipMillis > SHORT_AUDIO_MS || !followingPending(text)) return true
        val budget = minOf(remaining(), hedgeMillis(clipMillis, speed()))
        if (budget > 0) awaitFollowing(text, budget)
        return true
    }

    companion object {
        private val processLocalOutputSeen = AtomicBoolean(false)
        const val WARM_LANDING_BUDGET_MS = 2_300L
        const val COLD_LANDING_BUDGET_MS = 9_300L
        const val SHORT_COMPLETION_GRACE_MS = 100L
        const val SHORT_TEXT_CHARS = 48
        const val SHORT_AUDIO_MS = 1_800L
        const val BASE_HEDGE_MS = 1_000L
        /** Conservative: do not reduce the measured hedge at slow rates, but
         * compensate for short titles consumed at faster rates. */
        fun hedgeMillis(clipMillis: Long, speed: Float): Long {
            val extra = if (speed.isFinite() && speed > 1f) {
                (clipMillis - clipMillis / speed.toDouble()).toLong().coerceAtLeast(0)
            } else 0L
            return BASE_HEDGE_MS + extra
        }

        fun needsPrefill(first: String, next: String): Boolean =
            next.length >= 60 && next.length >= 2 * first.length
    }
}
