package com.chmouel.liseur.tts

import android.content.Context
import com.google.mediapipe.tasks.audio.texttospeech.AudioChunk
import com.google.mediapipe.tasks.audio.texttospeech.SynthesisOptions
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeech
import com.google.mediapipe.tasks.audio.texttospeech.TextToSpeechOptions
import com.google.mediapipe.tasks.core.BaseOptions
import com.google.mediapipe.tasks.core.Delegate
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** The two voices Rafael selected; the reader's language/voice UI remains unchanged. */
internal object KokoroVoiceCatalogue {
    val defaults = mapOf("en" to "af_heart", "es" to "ef_dora")
    val voices = listOf(DeviceVoice("af_heart", "en-US", 1), DeviceVoice("ef_dora", "es-ES", 1))
    fun label(id: String) = when (id) {
        "af_heart" -> "Kokoro · Heart"
        "ef_dora" -> "Kokoro · Dora"
        else -> id
    }
}

/** Reuses the existing reader's synthesis, cache, prefetch and player contracts.
 * One model session, one serialized request. Neither Android's default TTS
 * nor a remote server is changed. The bundled model is verified before use. */
internal class KokoroDeviceTts(private val context: Context) {
    private val lock = Mutex()
    private var engine: TextToSpeech? = null
    suspend fun voices(): List<DeviceVoice> = KokoroVoiceCatalogue.voices
    suspend fun engine(): String = "kokoro-mediapipe-1.4.0"
    suspend fun defaultVoice(): String = "af_heart"

    /** Loads weights and prepares the local engine; speaks no book text. */
    suspend fun warmUp() = lock.withLock { loadedEngine(); Unit }

    suspend fun synthesize(text: String, voiceId: String): SpeechAudio {
        // Preview and narration use the same cancellable native lifecycle: a canceled
        // voice preview must not hold the single model in front of Listen.
        val result = ByteArrayOutputStream()
        val marks = ArrayList<AudibleWordMark>()
        stream(text, voiceId).collect { chunk ->
            if (chunk.pcm.size > SpeechAudio.MAX_PCM_BYTES - result.size()) {
                throw SpeechError.InvalidResponse("Kokoro audio too long")
            }
            result.write(chunk.pcm)
            marks.addAll(chunk.wordMarks)
        }
        if (result.size() == 0) throw SpeechError.InvalidResponse("empty Kokoro request")
        return SpeechAudio(result.toByteArray(), marks.toList())
    }

    fun stream(text: String, voiceId: String) = nativeSpeechFlow<SpeechAudio> {
        lock.withLock {
            if (KokoroVoiceCatalogue.voices.none { it.id == voiceId }) throw SpeechError.InvalidVoice()
            try {
                val tts = loadedEngine()
                val timingAudit = KokoroWordTimingAudit.sink != null
                val auditId = if (NarrationAudit.sink != null || timingAudit) NarrationAudit.nextRequest() else 0L
                var framesBefore = 0L
                val mapper = NativeWordMarkMapper(text)
                val quietAudit = KokoroPunctuationAudit.open(auditId, text)
                var auditChunks = 0
                if (auditId != 0L) NarrationAudit.event("synthesis_begin", auditId, queued = text.length.toLong())
                pullNativeSpeech(
                    open = {
                        val stream = tts.openStream(text, SynthesisOptions(voiceId = voiceId), finishInput = true)
                        object : NativeSpeechReader<AudioChunk> {
                            override fun readNext() = stream.readNext()
                            override fun cancel() = stream.cancel()
                            override fun close() = stream.close()
                        }
                    },
                    cancelOpening = tts::cancel,
                ) { chunk ->
                    currentCoroutineContext().ensureActive()
                    quietAudit?.let { runCatching { it.arrived(chunk.chunkIndex, framesBefore, chunk.samples.size, chunk.isFinal) } }
                    if (chunk.samples.isNotEmpty()) {
                        if (auditId != 0L) NarrationAudit.event("synthesis_chunk", auditId, queued = chunk.samples.size.toLong())
                        val marks = runCatching {
                            if (chunk.wordTimestamps.size > 256) emptyList() else mapper.chunk(
                                chunk.wordTimestamps.map { r ->
                                    RawNativeWordMark(r.word, r.startChar, r.endChar, r.startSec, r.endSec)
                                }, framesBefore, chunk.samples.size, chunk.sampleRateHz,
                            )
                        }.getOrDefault(emptyList())
                        val audio = KokoroPcm.encode(chunk.samples, chunk.sampleRateHz, marks)
                        emit(audio)
                        quietAudit?.let { runCatching { it.observe(audio.pcm, framesBefore, marks) } }
                    }
                    if (timingAudit && auditChunks++ < 12) {
                        // The probe is best-effort; collecting metadata never changes
                        // audio acceptance or throws into the live narration path.
                        runCatching { KokoroWordTimingAudit.wordTimings(auditId, text, framesBefore, chunk) }
                    }
                    framesBefore += chunk.samples.size
                }
                quietAudit?.let { runCatching { it.finish() } }
                if (auditId != 0L) NarrationAudit.event("synthesis_end", auditId)
            } catch (e: CancellationException) {
                // The per-stream abort/close in pullNativeSpeech owns cancellation;
                // never cancel the shared engine after a successor has acquired it.
                throw e
            } catch (e: SpeechError) {
                throw e
            } catch (e: Exception) {
                runCatching { engine?.close() }
                engine = null
                throw SpeechError.InvalidResponse("Kokoro streaming error: ${e.javaClass.simpleName}")
            }
        }
    }

    private suspend fun loadedEngine(): TextToSpeech = engine ?: withContext(Dispatchers.IO) {
                val auditId = if (NarrationAudit.sink != null) NarrationAudit.nextRequest() else 0L
                if (auditId != 0L) NarrationAudit.event("model_prepare_begin", auditId)
                val model = verifiedModel()
                currentCoroutineContext().ensureActive()
                if (auditId != 0L) NarrationAudit.event("model_verified", auditId)
                // Mirror Google's sample's Auto delegate selection; report real device timing before release.
                val options = { delegate: Delegate ->
                    TextToSpeechOptions(
                        baseOptions = BaseOptions.builder().setModelAssetPath(model.absolutePath)
                            .setDelegate(delegate).build(),
                        defaultVoiceId = "af_heart",
                        targetBucket = 0, // SDK adaptive phoneme buckets; do not force tiny 64-token cuts.
                        cacheDir = context.cacheDir.absolutePath,
                    )
                }
                val created = try {
                    TextToSpeech.create(options(Delegate.GPU)).also {
                        if (auditId != 0L) NarrationAudit.event("model_gpu_ready", auditId)
                    }
                } catch (e: Exception) {
                    if (e is CancellationException) throw e
                    // GPU creation is synchronous. If the owner left while it
                    // was failing, don't start an expensive CPU fallback too.
                    currentCoroutineContext().ensureActive()
                    if (auditId != 0L) NarrationAudit.event("model_gpu_failed_cpu_begin", auditId)
                    TextToSpeech.create(options(Delegate.CPU)).also {
                        if (auditId != 0L) NarrationAudit.event("model_cpu_ready", auditId)
                    }
                }
                try {
                    currentCoroutineContext().ensureActive()
                    engine = created
                    created
                } catch (e: CancellationException) {
                    runCatching { created.close() }
                    throw e
                }
            }

    private suspend fun verifiedModel(): File {
        val coroutine = currentCoroutineContext()
        return KokoroModelFile.stage(
            File(context.filesDir, "quiet-kokoro.litertlm"),
            expectedSize = 294_783_298L,
            expectedSha256 = "e7b931ee5d4b7104012a838c9eee240d19ea69cb3ca269041a3274f83dbb7fa1",
            openAsset = { context.assets.open("quiet-kokoro.litertlm") },
            cancellationCheck = { coroutine.ensureActive() },
        )
    }
}

/** Verifies the extracted file (not just the incoming APK bytes), then
 * atomically installs it. A cancelled speculative warmup must not hash or
 * copy an entire 295 MB model unnecessarily or leave a partial behind. */
internal object KokoroModelFile {
    fun stage(
        file: File,
        expectedSize: Long,
        expectedSha256: String,
        openAsset: () -> InputStream,
        cancellationCheck: () -> Unit,
    ): File {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        fun hash(f: File): String {
            val digest = MessageDigest.getInstance("SHA-256")
            f.inputStream().buffered().use { input ->
                val b = ByteArray(1024 * 1024)
                while (true) {
                    cancellationCheck()
                    val n = input.read(b)
                    if (n < 0) break
                    digest.update(b, 0, n)
                }
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
        cancellationCheck()
        // Same digest guarantee as before, including on process restart.
        // A wrong length can never have the expected content.
        if (file.isFile && file.length() == expectedSize && hash(file) == expectedSha256) {
            cancellationCheck()
            return file
        }
        try {
            tmp.delete() // stale partial left by process death, under engine mutex
            val space = checkNotNull(file.parentFile).usableSpace
            if (space in 1 until expectedSize) throw IOException("Not enough free storage to stage local model")
            openAsset().use { src ->
                tmp.outputStream().buffered().use { dst ->
                    val b = ByteArray(1024 * 1024)
                    var copied = 0L
                    while (true) {
                        cancellationCheck()
                        val n = src.read(b)
                        if (n < 0) break
                        copied += n
                        if (copied > expectedSize) throw IOException("Model exceeds expected length")
                        dst.write(b, 0, n)
                    }
                }
            }
            if (tmp.length() != expectedSize || hash(tmp) != expectedSha256) {
                throw IOException("Model checksum mismatch")
            }
            cancellationCheck()
            if (!tmp.renameTo(file)) throw IOException("Model install failed")
            return file
        } finally { tmp.delete() }
    }
}

/** The existing SpeechAudio contract uses 24 kHz little-endian PCM16. */
internal object KokoroPcm {
    fun encode(samples: FloatArray, rate: Int, marks: List<AudibleWordMark> = emptyList()): SpeechAudio {
        if (rate != SpeechAudio.SAMPLE_RATE || samples.isEmpty() || samples.size > SpeechAudio.MAX_PCM_BYTES / 2) {
            throw SpeechError.InvalidResponse("Kokoro audio format or length")
        }
        val pcm = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val sample = samples[i]
            if (!sample.isFinite()) throw SpeechError.InvalidResponse("Non-finite audio")
            val value = (sample.coerceIn(-1f, 1f) * 32767f).toInt()
            pcm[2*i] = value.toByte()
            pcm[2*i+1] = (value shr 8).toByte()
        }
        return SpeechAudio(pcm, marks)
    }
}
