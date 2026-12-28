package com.chmouel.liseur.tts

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.PlaybackParams
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext
import kotlin.math.ceil

/** Where decoded speech is heard. */
interface PcmOutput {
    /**
     * Plays [pcm] (16-bit mono at [SpeechAudio.SAMPLE_RATE]) from frame
     * [fromFrame] and returns once the last frame has been heard, not merely
     * written. Cancellable.
     */
    suspend fun play(pcm: ByteArray, fromFrame: Int = 0)

    /** Same request and frame clock, but PCM may be produced incrementally. */
    suspend fun playStream(chunks: Flow<ByteArray>, fromFrame: Int = 0) {
        val joined = ByteArrayOutputStream()
        chunks.collect { joined.write(it) }
        play(joined.toByteArray(), fromFrame)
    }

    /**
     * Silences at once and drops anything queued. Synchronous, idempotent,
     * safe on the main thread. Returns the frame of the clip being played
     * that had been heard, or null when none was playing.
     */
    fun halt(): Int?

    /** Nonblocking snapshot of actual source-frame head. Identity distinguishes
     * retained previous clip from the next clip before its first output. */
    fun headSnapshot(): PcmHeadSnapshot? = null
    fun clipIdentity(): Any? = headSnapshot()?.clipIdentity
    /** Optional actual track rate; null until this output has prepared a track. */
    val effectiveRate: StateFlow<AppliedRate?>? get() = null

    fun release()
}

class PcmOutputException(message: String) : Exception(message)

/**
 * The bytes to give the [AudioTrack] that plays up to [ReadAloudSpeed.MAX].
 *
 * The framework refuses a playback rate whose stretched audio would not fit
 * the track's buffer, and a stretched track spends the same audio in less
 * time, so what it needs is the minimum buffer scaled by the speed. Doubling
 * [AudioTrack.getMinBufferSize] (the earlier sizing) held up to 2×, which is
 * why faster speeds were refused outright. The tenth over leaves room for
 * rounding. [minimumBytes] is the mono 16-bit minimum, so two bytes a frame.
 */
internal fun speechBufferBytes(minimumBytes: Int): Int =
    ceil(minimumBytes / 2.0 * ReadAloudSpeed.MAX * BUFFER_SLACK).toInt() * 2

private const val BUFFER_SLACK = 1.1

/** Create the potentially blocking HAL track without holding the stop/write monitor. */
internal fun createSpeechTrack(): AudioTrack {
    val minimum = AudioTrack.getMinBufferSize(
        SpeechAudio.SAMPLE_RATE,
        AudioFormat.CHANNEL_OUT_MONO,
        AudioFormat.ENCODING_PCM_16BIT,
    )
    if (minimum <= 0) throw PcmOutputException("No PCM output")
    return AudioTrack.Builder()
        .setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build(),
        )
        .setAudioFormat(
            AudioFormat.Builder()
                .setSampleRate(SpeechAudio.SAMPLE_RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build(),
        )
        .setTransferMode(AudioTrack.MODE_STREAM)
        .setBufferSizeInBytes(speechBufferBytes(minimum))
        .build()
        .also {
            if (it.state != AudioTrack.STATE_INITIALIZED) {
                it.release()
                throw PcmOutputException("PCM output did not initialise")
            }
        }
}

/**
 * One [AudioTrack] reused for every sentence.
 *
 * Writes are non-blocking and made under a lock that [halt] also takes, so
 * a halt can never be followed by a stale chunk from the sentence it
 * stopped. Completion is the playback head reaching the frames written.
 *
 * [speed] is read as it plays, so a new speed is heard mid-sentence; the
 * track stretches time and keeps the pitch.
 */
class AudioTrackPcmOutput(
    private val speed: () -> Float = { 1f },
    private val writer: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1),
    private val newTrack: () -> AudioTrack = ::createSpeechTrack,
    private val rateChanges: Flow<Float> = emptyFlow(),
) : PcmOutput {
    private val lock = Any()
    private var track: AudioTrack? = null
    private var turn = 0L
    private var rateState = TrackRateState()
    private val mutableEffectiveRate = MutableStateFlow<AppliedRate?>(null)
    override val effectiveRate = mutableEffectiveRate.asStateFlow()

    /** The clip of the current turn: where its frames start on the track's head, and its bounds. Under [lock]. */
    // Retain it through completion: a pause can precede the handoff back to the engine.
    private var clip: Clip? = null

    /** The speed the track plays at, set to [speed] first. Under [lock]. */
    private fun speedLocked(track: AudioTrack): Float {
        val previous = rateState.value
        val status = rateState.request(speed()) { wanted ->
            val audited = NarrationAudit.sink != null
            val started = if (audited) System.nanoTime() else 0L
            try {
                track.playbackParams = PlaybackParams().allowDefaults()
                    .setSpeed(wanted).setPitch(1f)
                    .setAudioFallbackMode(PlaybackParams.AUDIO_FALLBACK_MODE_FAIL)
            } finally {
                if (audited) NarrationAudit.event("rate_setter_duration:" + wanted, 0, gapMillis = (System.nanoTime() - started) / 1_000_000L)
            }
        }
        mutableEffectiveRate.value = status
        if (status != previous && NarrationAudit.sink != null) {
            NarrationAudit.event("rate_applied:" + status.requested + ":" + status.effective + ":" + status.rejected, 0)
        }
        return status.effective
    }

    /** Create outside the stop/write lock, but install only in the request's generation.
     * A stop or release while the constructor is in the HAL wins immediately. */
    private suspend fun trackFor(expectedTurn: Long): AudioTrack {
        synchronized(lock) {
            if (turn != expectedTurn) throw CancellationException("stale PCM request")
            track?.let { return it }
        }
        val fresh = newTrack()
        var installed = false
        try {
            coroutineContext.ensureActive()
            return synchronized(lock) {
                if (turn != expectedTurn) throw CancellationException("stale PCM request")
                track ?: fresh.also {
                    track = it
                    rateState = TrackRateState()
                    mutableEffectiveRate.value = null
                    installed = true
                }
            }
        } finally {
            // No stale constructor may attach, play or leak a second native track.
            if (!installed) fresh.release()
        }
    }

    override suspend fun play(pcm: ByteArray, fromFrame: Int) =
        playStream(flowOf(pcm), fromFrame)

    /** One AudioTrack and one request generation across the native PCM chunks.
     * No per-chunk drain/restart. Count actual source frames for pause/seek. */
    override suspend fun playStream(chunks: Flow<ByteArray>, fromFrame: Int) {
        // Snapshot before dispatch so a queued writer cannot inherit a generation
        // created by a stop that was issued after this request.
        val myTurn = synchronized(lock) { turn }
        withContext(writer) { playInTurn(chunks, fromFrame, myTurn) }
    }

    private suspend fun playInTurn(chunks: Flow<ByteArray>, fromFrame: Int, myTurn: Long) {
        val from = fromFrame.coerceAtLeast(0)
        val active = trackFor(myTurn)
        val playing = synchronized(lock) {
            if (turn != myTurn || track !== active) throw CancellationException("stale PCM request")
            val t = active
            if (android.os.Build.VERSION.SDK_INT >= 31) {
                // Avoid waiting for a large hardware buffer before the first word.
                runCatching { t.setStartThresholdInFrames(minOf(t.bufferSizeInFrames, SpeechAudio.SAMPLE_RATE / 100)) }
            }
            speedLocked(t)
            if (t.playState != AudioTrack.PLAYSTATE_PLAYING) t.play()
            val c = Clip(turn, t.playbackHeadPosition.toLong() and 0xffffffffL, from, from)
            clip = c
            c
        }
        // Same serialized writer dispatcher, independent of suspended
        // chunks.collect. Existing queued PCM can change rate immediately.
        // The clip/turn check makes a late profile emission harmless on stop.
        val rateWatcher = CoroutineScope(coroutineContext).launch {
            rateChanges.collect {
                synchronized(lock) {
                    if (turn == myTurn && clip === playing && track === active) speedLocked(active)
                }
            }
        }
        val frameMs = 1000.0 / SpeechAudio.SAMPLE_RATE
        val stallNanos = ((active.bufferSizeInFrames * frameMs / ReadAloudSpeed.MIN).toLong() + STALL_SLACK_MS) * 1_000_000
        var sourceFrames = 0
        var writtenFrames = 0
        val auditId = if (NarrationAudit.sink != null) NarrationAudit.nextRequest() else 0L
        if (auditId != 0L) {
            coroutineContext[NarrationAudit.OutputIdentity]?.let { identity ->
                NarrationAudit.event("output_identity:" + identity.textSha, auditId, heard = from.toLong())
            }
        }
        val auditWritten = AtomicInteger()
        val auditor: Job? = if (auditId == 0L) null else CoroutineScope(coroutineContext).launch(Dispatchers.Default) {
            NarrationAudit.event("output_start", auditId)
            var heardBefore = 0L
            var lastAdvance = System.nanoTime()
            var lastHeartbeat = lastAdvance
            var stalled = false
            while (true) {
                val snapshot = synchronized(lock) {
                    if (turn != myTurn || clip !== playing) null else
                        ((active.playbackHeadPosition.toLong() and 0xffffffffL) - playing.base) to active.underrunCount
                } ?: break
                val (heard, underruns) = snapshot
                if (heard > heardBefore) {
                    if (heardBefore == 0L) NarrationAudit.event("head_first", auditId, heard, auditWritten.get().toLong(), underruns)
                    else if ((System.nanoTime() - lastAdvance) / 1_000_000 > 100) {
                        NarrationAudit.event("head_resumed_after_stall", auditId, heard, auditWritten.get().toLong(), underruns, (System.nanoTime() - lastAdvance) / 1_000_000)
                    }
                    lastAdvance = System.nanoTime()
                    if ((lastAdvance - lastHeartbeat) / 1_000_000 >= 1_000) {
                        NarrationAudit.event("head_progress", auditId, heard, auditWritten.get().toLong(), underruns)
                        lastHeartbeat = lastAdvance
                    }
                    heardBefore = heard
                    stalled = false
                } else if (heard > 0L && !stalled && (System.nanoTime() - lastAdvance) / 1_000_000L > 100L) {
                    stalled = true
                    // queued is total physically written source frames for
                    // this output, not native synthesis or chapter position.
                    NarrationAudit.event("head_stall_begin", auditId, heard,
                        auditWritten.get().toLong(), underruns,
                        (System.nanoTime() - lastAdvance) / 1_000_000L)
                }
                delay(10L)
            }
        }
        try {
        suspend fun write(bytes: ByteArray, start: Int = 0) {
            var offset = start
            var progressAt = System.nanoTime()
            while (offset < bytes.size) {
                coroutineContext.ensureActive()
                val n = synchronized(lock) {
                    if (turn != myTurn) throw CancellationException("stale PCM request")
                    speedLocked(active)
                    active.write(bytes, offset, bytes.size - offset, AudioTrack.WRITE_NON_BLOCKING)
                }
                if (n < 0) throw PcmOutputException("PCM write failed: $n")
                if (n > 0) {
                    if (auditId != 0L && writtenFrames == 0) NarrationAudit.event("first_write", auditId, 0, (n/2).toLong())
                    NarrationAudit.pcmSink?.invoke(auditId, bytes, offset, n)
                }
                offset += n
                writtenFrames += n / 2
                if (auditId != 0L) auditWritten.set(writtenFrames)
                if (n > 0) progressAt = System.nanoTime()
                else {
                    if (System.nanoTime() - progressAt > stallNanos) throw PcmOutputException("PCM output stalled")
                    delay(WRITE_WAIT_MS)
                }
            }
        }
        chunks.collect { bytes ->
            coroutineContext.ensureActive()
            val previous = sourceFrames
            sourceFrames += bytes.size / 2
            val skip = (from - previous).coerceIn(0, bytes.size / 2) * 2
            synchronized(lock) {
                if (turn != myTurn) throw CancellationException("stale PCM request")
                playing.frames = maxOf(from, sourceFrames)
            }
            if (skip < bytes.size) write(bytes, skip)
        }
        // If even the whole clip is shorter than the hardware start threshold,
        // pad only once at end, never between generated chunks.
        if (writtenFrames == 0) return
        val threshold = if (android.os.Build.VERSION.SDK_INT >= 31) {
            runCatching { active.startThresholdInFrames }.getOrDefault(active.bufferSizeInFrames)
        } else active.bufferSizeInFrames
        if (writtenFrames < threshold) {
            if (auditId != 0L) NarrationAudit.event("padding", auditId, 0, (threshold - writtenFrames).toLong())
            write(ByteArray((threshold - writtenFrames) * 2))
        }
        val target = playing.base + writtenFrames
        val deadline = System.nanoTime() + stallNanos
        while (true) {
            coroutineContext.ensureActive()
            val (head, rate) = synchronized(lock) {
                if (turn != myTurn) throw CancellationException("stale PCM request")
                (active.playbackHeadPosition.toLong() and 0xffffffffL) to speedLocked(active)
            }
            if (head >= target) {
                if (auditId != 0L) NarrationAudit.event("head_end", auditId, head - playing.base, writtenFrames.toLong(), active.underrunCount)
                break
            }
            if (System.nanoTime() > deadline) throw PcmOutputException("PCM output stalled")
            delay(((target - head) * frameMs / rate).toLong().coerceIn(1, POLL_MS))
        }
        } finally {
            rateWatcher.cancel()
            auditor?.cancel()
        }
    }

    override fun clipIdentity(): Any? = synchronized(lock) { clip?.takeIf { it.turn == turn } }

    override fun headSnapshot(): PcmHeadSnapshot? = synchronized(lock) {
        val c = clip?.takeIf { it.turn == turn } ?: return@synchronized null
        val t = track ?: return@synchronized null
        val delta = (t.playbackHeadPosition.toLong() and 0xffffffffL) - c.base
        // A clip can be installed while the hardware has not played any
        // frame yet, including a nonzero resume offset. No premature mark.
        PcmHeadSnapshot(c, if (delta <= 0) null else
            (c.from + delta).coerceAtMost(c.frames.toLong()).toInt())
    }

    override fun halt(): Int? = synchronized(lock) {
        val playing = clip?.takeIf { it.turn == turn }
        clip = null
        turn++
        track?.run {
            // Read before the flush, which may move the head.
            val heard = playing?.let { c ->
                val head = playbackHeadPosition.toLong() and 0xffffffffL
                (c.from + (head - c.base).coerceAtLeast(0)).coerceAtMost(c.frames.toLong()).toInt()
            }
            if (playState == AudioTrack.PLAYSTATE_PLAYING) pause()
            flush()
            heard
        }
    }

    override fun release() {
        synchronized(lock) {
            turn++
            clip = null
            track?.release()
            track = null
            mutableEffectiveRate.value = null
        }
    }

    private class Clip(val turn: Long, val base: Long, val from: Int, var frames: Int)

    private companion object {
        const val WRITE_WAIT_MS = 10L
        const val POLL_MS = 20L
        const val STALL_SLACK_MS = 2_000L
    }
}
