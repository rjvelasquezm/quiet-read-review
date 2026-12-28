package com.chmouel.liseur.tts

import kotlin.math.roundToLong

/** Character indexes are canonical UTF-16, inclusive IntRange; PCM frames
 * are source-clip absolute, not wall-clock or playback-speed adjusted.
 * NATIVE_ESTIMATE is deliberately not a forced acoustic alignment. */
enum class WordMarkProvenance { NATIVE_ESTIMATE }
data class AudibleWordMark(
    val sourceRange: IntRange,
    val startFrame: Int,
    val endFrame: Int, // exclusive
    val provenance: WordMarkProvenance = WordMarkProvenance.NATIVE_ESTIMATE,
)
internal data class RawNativeWordMark(
    val word: String,
    val startByte: Int,
    val endByte: Int,
    val startSec: Float,
    val endSec: Float,
)

/** Pinned native API documents UTF-8 bytes. Actual Pixel ASCII multi-chunk
 * QWTA verifies global time and offsets; do not add framesBefore twice.
 * Reject incompatible char encodings, normalization or out-of-order marks.
 * No timing guess, no text retained beyond this synthesis. */
internal class NativeWordMarkMapper(private val text: String) {
    private val boundary: Map<Int,Int>? = utf8Boundaries(text)
    private var lastChar = 0
    private var lastFrame = 0
    fun chunk(raw: List<RawNativeWordMark>, before: Long, frames: Int, rate: Int): List<AudibleWordMark> {
        val map = boundary ?: return emptyList()
        if (rate != SpeechAudio.SAMPLE_RATE || before < 0 || frames <= 0 ||
            before + frames > Int.MAX_VALUE || raw.isEmpty() || raw.size > 256) return emptyList()
        val result = ArrayList<AudibleWordMark>(raw.size)
        var previousChar = lastChar
        var previousFrame = lastFrame
        for (r in raw) {
            val first = map[r.startByte] ?: return emptyList()
            val end = map[r.endByte] ?: return emptyList()
            if (first < previousChar || end <= first ||
                text.substring(first, end) != r.word || r.word.isBlank()) return emptyList()
            if (!r.startSec.isFinite() || !r.endSec.isFinite() ||
                r.startSec < 0 || r.endSec <= r.startSec) return emptyList()
            val start = (r.startSec.toDouble() * rate).roundToLong()
            val finish = (r.endSec.toDouble() * rate).roundToLong()
            // One sample is the only rounding tolerance; no fallback to
            // chunk-relative units or clamping inconsistent timings.
            if (start < before - 1 || finish > before + frames + 1 ||
                start < previousFrame - 1 || finish <= start) return emptyList()
            val boundedStart = maxOf(start, before, previousFrame.toLong()).toInt()
            val boundedEnd = minOf(finish, before + frames).toInt()
            if (boundedEnd <= boundedStart) return emptyList()
            if (r.word.any { it.isLetterOrDigit() }) {
                result += AudibleWordMark(first until end, boundedStart, boundedEnd)
            }
            previousChar = end
            previousFrame = boundedEnd
        }
        lastChar = previousChar
        lastFrame = previousFrame
        return result
    }

    companion object {
        private fun utf8Boundaries(s: String): Map<Int,Int>? {
            if (s.length > 4096) return null
            val result = HashMap<Int,Int>()
            var i = 0
            var bytes = 0
            result[0] = 0
            while (i < s.length) {
                val code = s.codePointAt(i)
                // An unpaired UTF-16 surrogate must not turn into a
                // replacement byte and produce misleading source offsets.
                if (code in 0xD800..0xDFFF) return null
                i += Character.charCount(code)
                bytes += when {
                    code < 0x80 -> 1
                    code < 0x800 -> 2
                    code < 0x10000 -> 3
                    else -> 4
                }
                result[bytes] = i
            }
            return result
        }
    }
}

/** No interpolation. Between reported word intervals there is no active
 * mark. Polling an actual head at faster speed may skip a tiny word but
 * never publishes a word whose reported start is still in the future. */
internal fun audibleWordAt(marks: List<AudibleWordMark>, heardFrame: Int): AudibleWordMark? {
    var lo = 0
    var hi = marks.size
    while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (marks[mid].startFrame <= heardFrame) lo = mid + 1 else hi = mid
    }
    return marks.getOrNull(lo - 1)?.takeIf { heardFrame < it.endFrame }
}

data class PcmHeadSnapshot(val clipIdentity: Any, val sourceFrame: Int?)
