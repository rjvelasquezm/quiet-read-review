package com.chmouel.liseur.tts

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.InternalCoroutinesApi
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.job

/** A blocking native pull stream with an out-of-band abort. */
internal interface NativeSpeechReader<T> : AutoCloseable {
    fun readNext(): T?
    fun cancel()
}

/** JNI start/read/PCM conversion belongs off Main. At most one chunk queues across this boundary. */
internal fun <T> nativeSpeechFlow(block: suspend FlowCollector<T>.() -> Unit): Flow<T> =
    flow(block).buffer(1).flowOn(Dispatchers.IO)

/** The SDK's ordinary completion hook runs only after a blocked native read returns.
 * An on-cancelling hook aborts that read before completion. Serialize cancellation
 * against stream destruction: never call a stale native pointer or the next request's engine.
 * If opening itself is blocked, the engine abort is the only available cancellation API. */
@OptIn(InternalCoroutinesApi::class)
internal suspend fun <T> pullNativeSpeech(
    open: () -> NativeSpeechReader<T>,
    cancelOpening: () -> Unit,
    emit: suspend (T) -> Unit,
) {
    val context = currentCoroutineContext()
    val gate = Any()
    var active: NativeSpeechReader<T>? = null
    var closing = false
    val cancellation = context.job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
        if (cause != null) synchronized(gate) {
            if (!closing) runCatching { active?.cancel() ?: cancelOpening() }
        }
    }
    var owned: NativeSpeechReader<T>? = null
    try {
        context.ensureActive()
        val reader = open()
        owned = reader
        synchronized(gate) { active = reader }
        context.ensureActive()
        while (true) {
            context.ensureActive()
            val next = reader.readNext() ?: break
            context.ensureActive()
            emit(next)
        }
    } finally {
        // Wait only for the documented lock-free abort call, never for native destroy;
        // a late cancellation handler sees closing and does not touch its handle.
        synchronized(gate) { closing = true; active = null }
        cancellation.dispose()
        owned?.close()
    }
}
