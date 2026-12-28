package com.chmouel.liseur.tts

import android.os.SystemClock
import java.util.concurrent.atomic.AtomicLong
import java.security.MessageDigest
import java.util.Locale
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** Opt-in instrumentation only. No book text, external telemetry or production logs.
 * Frame counters describe digital output, not acoustic microphone proof. */
internal object NarrationAudit {
    data class Event(
        val kind: String, val at: Long, val request: Long,
        val heard: Long = 0, val queued: Long = 0, val underruns: Int = 0, val gapMillis: Long = 0,
    )
    /** Test-only correlation, carried with the actual PCM call rather than sampled
     * from whatever mutable reader cursor happens to be active afterwards. */
    class OutputIdentity(val textSha: String) : AbstractCoroutineContextElement(Key) {
        companion object Key : CoroutineContext.Key<OutputIdentity>
    }
    fun fingerprint(text: String): String {
        val normalized = Regex("[a-z0-9]+").findAll(text.lowercase(Locale.ROOT))
            .joinToString(" ") { it.value }
        return MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
    private val ids = AtomicLong()
    @Volatile var sink: ((Event) -> Unit)? = null
    @Volatile var pcmSink: ((Long, ByteArray, Int, Int) -> Unit)? = null
    fun nextRequest(): Long = ids.incrementAndGet()
    fun event(kind: String, id: Long, heard: Long = 0, queued: Long = 0, underruns: Int = 0, gapMillis: Long = 0) {
        sink?.let { it(Event(kind, SystemClock.elapsedRealtime(), id, heard, queued, underruns, gapMillis)) }
    }
}
