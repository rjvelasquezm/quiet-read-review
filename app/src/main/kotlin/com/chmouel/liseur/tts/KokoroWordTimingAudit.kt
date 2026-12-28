package com.chmouel.liseur.tts

import com.google.mediapipe.tasks.audio.texttospeech.AudioChunk
import java.security.MessageDigest
import java.util.Locale

/** Opt-in synthetic instrumentation; no production logs or retained source/word text. */
internal object KokoroWordTimingAudit {
    // Raw SDK times/offsets, plus on-device verification bits; never retain word or source text.
    // This is synthetic test instrumentation, not a production alignment implementation.
    data class WordTiming(
        val startChar: Int, val endChar: Int, val startSec: Float, val endSec: Float,
        val matchMask: Int, // 1=UTF-8 bytes, 2=UTF-16 units, 4=JNI modified UTF-8 bytes
    )
    data class WordTimingChunk(
        val request: Long, val chunkIndex: Int, val framesBefore: Long,
        val sampleCount: Int, val sampleRateHz: Int, val final: Boolean,
        val inputUtf16: Int, val inputUtf8: Int, val inputModifiedUtf8: Int,
        val inputSha256: String, val normalizedSha256: String, val totalMarkers: Int, val words: List<WordTiming>,
    )
    @Volatile var sink: ((WordTimingChunk) -> Unit)? = null

    /** The sink is never installed by production. Capped even if a malformed SDK
     * response returns an excessive timestamp list. Compare ranges *inside* the
     * app, deliver only boolean match bits, not the strings themselves. */
    fun wordTimings(id: Long, text: String, framesBefore: Long, chunk: AudioChunk) {
        val receive = sink ?: return
        val utf8 = text.toByteArray(Charsets.UTF_8)
        val modifiedBoundaries = HashMap<Int, Int>()
        var modifiedLength = 0
        modifiedBoundaries[modifiedLength] = 0
        text.forEachIndexed { index, char ->
            modifiedLength += when (char.code) {
                in 1..0x7f -> 1
                in 0..0x7ff -> 2
                else -> 3
            }
            modifiedBoundaries[modifiedLength] = index + 1
        }
        val words = chunk.wordTimestamps.take(96).map { word ->
            val start = word.startChar
            val end = word.endChar
            var mask = 0
            if (start >= 0 && end > start && end <= utf8.size &&
                utf8.copyOfRange(start, end).toString(Charsets.UTF_8) == word.word) mask = mask or 1
            if (start >= 0 && end > start && end <= text.length &&
                text.substring(start, end) == word.word) mask = mask or 2
            val modifiedStart = modifiedBoundaries[start]
            val modifiedEnd = modifiedBoundaries[end]
            if (modifiedStart != null && modifiedEnd != null && modifiedEnd > modifiedStart &&
                text.substring(modifiedStart, modifiedEnd) == word.word) mask = mask or 4
            WordTiming(start, end, word.startSec, word.endSec, mask)
        }
        fun fingerprint(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        // Same normalized fingerprint as the separate output identity audit;
        // raw hash distinguishes punctuation/Unicode text. Both test-only.
        val normalized = Regex("[a-z0-9]+").findAll(text.lowercase(Locale.ROOT))
            .joinToString(" ") { it.value }
        receive(WordTimingChunk(id, chunk.chunkIndex, framesBefore, chunk.samples.size,
            chunk.sampleRateHz, chunk.isFinal, text.length, utf8.size, modifiedLength,
            fingerprint(utf8), fingerprint(normalized.toByteArray(Charsets.UTF_8)),
            chunk.wordTimestamps.size, words))
    }

}
