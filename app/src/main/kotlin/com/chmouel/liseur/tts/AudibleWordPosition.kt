package com.chmouel.liseur.tts

import com.chmouel.liseur.readaloud.ReadAloudWord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.readium.r2.shared.publication.Locator

/** Only one current audio request may publish or clear its ephemeral mark. */
internal class AudibleWordPosition {
    private var owner: Any? = null
    private val mutable = MutableStateFlow<ReadAloudWord?>(null)
    val current: StateFlow<ReadAloudWord?> = mutable.asStateFlow()
    fun begin(request: Any) {
        owner = request
        mutable.value = null
    }
    fun clear(request: Any? = null) {
        if (request == null || request == owner) {
            owner = null
            mutable.value = null
        }
    }
    /** A gap between timed words does not revoke the current request. */
    fun clearMark(request: Any) {
        if (request == owner) mutable.value = null
    }
    fun accept(request: Any, at: Locator, text: String, live: Locator,
               liveText: String, range: IntRange) {
        if (request != owner || at != live || text != liveText) return
        if (range.isEmpty() || range.first < 0 || range.last >= text.length) return
        if (text.substring(range).isBlank()) return
        fun splitsSurrogate(index: Int): Boolean = index in 1 until text.length &&
            Character.isHighSurrogate(text[index - 1]) && Character.isLowSurrogate(text[index])
        if (splitsSurrogate(range.first) || splitsSurrogate(range.last + 1)) return
        mutable.value = ReadAloudWord(request, at, text, range)
    }
}
