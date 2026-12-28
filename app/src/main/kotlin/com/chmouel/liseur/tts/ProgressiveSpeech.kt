package com.chmouel.liseur.tts

import kotlinx.coroutines.Deferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update

/** Bounded replay of PCM arriving from a native speech request. A pause can
 * replay a held request from its existing frame; no second playback cursor. */
internal class ProgressiveSpeech {
    private data class Snapshot(
        val pieces: List<ByteArray> = emptyList(),
        val wordMarks: List<AudibleWordMark> = emptyList(),
        val done: Boolean = false,
        val failure: Throwable? = null,
    )
    private val state = MutableStateFlow(Snapshot())

    fun append(pcm: ByteArray, marks: List<AudibleWordMark> = emptyList()) {
        if (pcm.isNotEmpty()) state.update {
            if (it.done) it else it.copy(pieces = it.pieces + pcm, wordMarks = it.wordMarks + marks)
        }
    }
    val wordMarks: List<AudibleWordMark> get() = state.value.wordMarks

    fun finish(failure: Throwable? = null) {
        state.update { if (it.done) it else it.copy(done = true, failure = failure) }
    }

    val hasFirst: Boolean get() = state.value.pieces.isNotEmpty()

    suspend fun awaitFirst() {
        val first = state.first { it.pieces.isNotEmpty() || it.done }
        if (first.pieces.isEmpty()) {
            first.failure?.let { throw it }
            throw SpeechError.InvalidResponse("empty streaming request")
        }
    }

    fun chunks(): Flow<ByteArray> = flow {
        var next = 0
        while (true) {
            val snapshot = state.first { it.pieces.size > next || it.done }
            while (next < snapshot.pieces.size) emit(snapshot.pieces[next++])
            if (snapshot.done) {
                snapshot.failure?.let { throw it }
                break
            }
        }
    }
}

internal class ProgressiveSpeechRequest(
    private val delegate: Deferred<SpeechAudio>,
    val progressive: ProgressiveSpeech,
) : Deferred<SpeechAudio> by delegate
