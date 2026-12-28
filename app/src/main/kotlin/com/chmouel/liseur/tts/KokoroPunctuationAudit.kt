package com.chmouel.liseur.tts

import java.util.concurrent.atomic.AtomicInteger

/** Exact intended PCM, 10ms RMS windows at -45 dBFS. Diagnostic, not a
 * speech detector or a permission to trim quiet phonemes. Global source
 * frames; a quiet interval can span two native chunks. */
internal class QuietRunScanner(
    private val receive: (Run) -> Unit,
) {
    data class Run(val start: Long, val end: Long, val seams: Int, val edge: String)
    private var frames = 0L
    private var count = 0
    private var squares = 0.0
    private var quietStart: Long? = null
    private var closed = false
    private val seams = mutableListOf<Long>()

    /** Input must be contiguous PCM16 mono exactly 24kHz, same encoded
     * bytes ultimately sent to the existing AudioTrack. */
    fun append(pcm: ByteArray, before: Long) {
        require(!closed && before == frames && pcm.size % 2 == 0)
        if (pcm.isEmpty()) return
        if (before > 0) seams += before
        var i = 0
        while (i < pcm.size) {
            val sample = ((pcm[i].toInt() and 0xff) or (pcm[i + 1].toInt() shl 8)).toShort().toDouble()
            squares += sample * sample
            i += 2; count++; frames++
            if (count == WINDOW_FRAMES) evaluate()
        }
    }

    private fun evaluate() {
        if (count == 0) return
        val at = frames - count
        if (squares / count <= MEAN_SQUARE_THRESHOLD) {
            if (quietStart == null) quietStart = at
        } else {
            closeRun(at, trailing = false)
        }
        count = 0; squares = 0.0
    }

    private fun closeRun(at: Long, trailing: Boolean) {
        val start = quietStart ?: return
        quietStart = null
        if (at - start < MIN_QUIET_FRAMES) return
        receive(Run(start, at, seams.count { it > start && it < at },
            when {
                start == 0L && trailing -> "all"
                start == 0L -> "leading"
                trailing -> "trailing"
                else -> "internal"
            }))
    }

    fun finish() {
        if (closed) return
        evaluate() // final partial (<10ms) window uses its actual samples
        closeRun(frames, trailing = true)
        closed = true
    }

    companion object {
        const val WINDOW_FRAMES = 240
        const val MIN_QUIET_FRAMES = 3600 // 150ms
        // 32768^2 * 10^(-45/10), mean square in PCM16 units.
        private const val MEAN_SQUARE_THRESHOLD = 33954.697598
    }
}

/** Explicit test-only enable, restricted to known synthetic fixture text
 * hashes and a small request budget. Normal app does no scan/hash/log. */
internal object KokoroPunctuationAudit {
    @Volatile private var hashes: Set<String> = emptySet()
    private val remaining = AtomicInteger(0)
    fun install(allowedHashes: Set<String>, maxRequests: Int = 8) {
        remaining.set(maxRequests.coerceIn(0, 12))
        hashes = allowedHashes.toSet()
    }
    fun clear() { hashes = emptySet(); remaining.set(0) }

    fun open(id: Long, text: String): Session? {
        val allow = hashes
        if (allow.isEmpty() || NarrationAudit.sink == null || id == 0L) return null
        val sha = NarrationAudit.fingerprint(text)
        if (sha !in allow || remaining.getAndDecrement() <= 0) return null
        return Session(id, text, sha)
    }

    internal class Session(private val id: Long, private val text: String, private val sha: String) {
        private val scanner = QuietRunScanner { run ->
            NarrationAudit.event("native_quiet_run:" + run.seams + ":" + run.edge, id,
                heard = run.start, queued = run.end, gapMillis = (run.end - run.start) / 24)
        }
        private var prev: AudibleWordMark? = null
        private val seams = mutableListOf<Long>()
        private var chunks = 0

        /** Called BEFORE encoding/emit, so time describes actual native chunk
         * arrival, not completion of our later diagnostic RMS pass. */
        fun arrived(index: Int, before: Long, count: Int, final: Boolean) {
            if (count > 0 && before > 0) seams += before
            NarrationAudit.event("native_chunk:" + sha + ":" + index + ":" + final, id,
                heard = before, queued = before + count)
            chunks++
        }

        /** Called AFTER handing PCM to existing Flow. Tests only; no startup
         * wait on future audio, no metadata-only false silence trim. */
        fun observe(pcm: ByteArray, before: Long, marks: List<AudibleWordMark>) {
            scanner.append(pcm, before)
            for (mark in marks) {
                val old = prev
                prev = mark
                if (old == null) continue
                val gap = old.sourceRange.last + 1
                val first = mark.sourceRange.first
                if (gap > first || gap < 0 || first > text.length || old.sourceRange.last !in text.indices) continue
                val intervening = text.substring(gap, first)
                // A missed or unmappable word is not a punctuation boundary.
                if (intervening.any { it.isLetterOrDigit() }) continue
                val chars = text[old.sourceRange.last] + intervening
                val punctuation = when {
                    chars.any { it in ",，" } -> "comma"
                    chars.any { it in ";；" } -> "semicolon"
                    chars.any { it in ":：" } -> "colon"
                    chars.any { it in "—–" } -> "dash"
                    chars.any { it in ".!?。！？" } -> "terminal"
                    else -> null
                } ?: continue
                val start = old.endFrame.toLong()
                val end = mark.startFrame.toLong()
                if (end < start) continue
                val crossings = seams.count { it > start && it < end }
                // Native marks are estimates. This interval is NOT proof of
                // acoustic silence; compare to scanner and actual head events.
                NarrationAudit.event("native_estimated_gap:" + punctuation + ":" + crossings + ":" + gap,
                    id, heard = start, queued = end, gapMillis = (end - start) / 24)
            }
        }
        fun finish() {
            scanner.finish()
            NarrationAudit.event("native_quiet_audit_end:" + sha, id, queued = chunks.toLong())
        }
    }
}
