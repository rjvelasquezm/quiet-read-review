package com.chmouel.liseur.tts

/** One cancellable user play intent, independent of the temporary transport pause. */
internal class ViewportSeekIntent {
    private var token: Any? = null
    val pending: Boolean get() = token != null

    fun begin(playing: Boolean): Any? {
        if (!playing && !pending) return null
        return Any().also { token = it }
    }

    fun owns(candidate: Any): Boolean = token === candidate
    fun finish(candidate: Any) {
        if (owns(candidate)) token = null
    }

    fun cancel() { token = null }
}
