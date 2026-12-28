package com.chmouel.liseur.readaloud

enum class NarrationMode { READ_ALONG, AUDIO_ONLY }

data class ModeSpeeds(val readAlong: Float = 1.25f, val audioOnly: Float = 1f) {
    operator fun get(mode: NarrationMode) = if (mode == NarrationMode.AUDIO_ONLY) audioOnly else readAlong
    fun with(mode: NarrationMode, value: Float) =
        if (mode == NarrationMode.AUDIO_ONLY) copy(audioOnly = value) else copy(readAlong = value)
}
