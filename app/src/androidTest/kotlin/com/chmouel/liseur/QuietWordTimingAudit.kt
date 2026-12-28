package com.chmouel.liseur

import android.util.Log
import com.chmouel.liseur.tts.KokoroWordTimingAudit
import org.json.JSONArray
import org.json.JSONObject

/** Bounded diagnostic of SDK timing semantics, not an acceptance assertion.
 * Only install from a known synthetic-only instrumentation test. */
internal class QuietWordTimingAudit {
    private val selected = linkedMapOf<Long, Int>()
    private val selectedByKind = IntArray(3)
    private var chunks = 0

    fun install() { KokoroWordTimingAudit.sink = ::capture }
    fun clear() { KokoroWordTimingAudit.sink = null }

    @Synchronized private fun capture(chunk: KokoroWordTimingAudit.WordTimingChunk) {
        if (chunks >= 48) return
        if (chunk.request !in selected) {
            // Reserve capacity for multi-clause and multi-byte input instead of
            // exhausting all slots on the first short headings.
            val kind = when {
                chunk.inputUtf8 != chunk.inputUtf16 -> 2
                chunk.inputUtf16 >= 100 -> 1
                else -> 0
            }
            if (selectedByKind[kind] >= 4) return
            selectedByKind[kind]++
            selected[chunk.request] = kind
        }
        chunks++
        fun emit(json: JSONObject) { Log.i("QuietWordTiming", "QWTA " + json.toString()) }
        emit(JSONObject().put("kind", "chunk").put("id", chunk.request)
            .put("index", chunk.chunkIndex).put("before", chunk.framesBefore)
            .put("samples", chunk.sampleCount).put("rate", chunk.sampleRateHz)
            .put("final", chunk.final).put("utf16", chunk.inputUtf16)
            .put("utf8", chunk.inputUtf8).put("mutf8", chunk.inputModifiedUtf8)
            .put("sha256", chunk.inputSha256).put("normalizedSha256", chunk.normalizedSha256)
            .put("markers", chunk.totalMarkers)
            .put("captured", chunk.words.size))
        // JSON string times preserve even malformed NaN/Inf for the checker.
        // Thirty rows per line keeps well below logcat's entry truncation.
        chunk.words.chunked(30).forEachIndexed { part, words ->
            val rows = JSONArray()
            words.forEach { word ->
                rows.put(JSONArray().put(word.startChar).put(word.endChar)
                    .put(word.startSec.toString()).put(word.endSec.toString())
                    .put(word.matchMask))
            }
            emit(JSONObject().put("kind", "markers").put("id", chunk.request)
                .put("index", chunk.chunkIndex).put("part", part).put("rows", rows))
        }
    }
}
