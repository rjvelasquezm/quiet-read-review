package com.chmouel.liseur.readaloud

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

enum class MiniTimeMode {
    RemainingChapter,
    ElapsedChapter,
    RemainingBook,
    ElapsedBook;

    val isBook: Boolean get() = this == RemainingBook || this == ElapsedBook

    fun effective(hasChapters: Boolean): MiniTimeMode = when {
        hasChapters -> this
        this == RemainingBook -> RemainingChapter
        this == ElapsedBook -> ElapsedChapter
        else -> this
    }

    fun next(hasChapters: Boolean): MiniTimeMode = if (hasChapters) {
        entries[(ordinal + 1) % entries.size]
    } else {
        when (effective(false)) {
            RemainingChapter -> ElapsedChapter
            else -> RemainingChapter
        }
    }
}

data class ListeningPresentation(
    val listenOnly: Boolean = false,
    val collapsed: Boolean = false,
    val wholeBook: Boolean = false,
    val miniTimeMode: MiniTimeMode = MiniTimeMode.RemainingChapter,
) {
    val fullScreen: Boolean get() = listenOnly && !collapsed
    val followsText: Boolean get() = !listenOnly
    val mode: NarrationMode get() = if (listenOnly) NarrationMode.AUDIO_ONLY else NarrationMode.READ_ALONG
}

/** The player size a listener last chose, which the next session opens in. */
enum class PlayerSize {
    MINI, EXPANDED, FULL;

    companion object {
        val Default = MINI
    }
}

val ListeningPresentation.size: PlayerSize
    get() = when {
        collapsed -> PlayerSize.MINI
        listenOnly -> PlayerSize.FULL
        else -> PlayerSize.EXPANDED
    }

/**
 * How a session opens in this size, playing or paused. [listenOnly] forces
 * listen only, as a recording without a transcript does.
 */
fun PlayerSize.opening(listenOnly: Boolean = false): ListeningPresentation =
    ListeningPresentation(listenOnly = listenOnly || this == PlayerSize.FULL, collapsed = this == PlayerSize.MINI)

/** [onResized] hears the listener's own collapse and expand, never a size set by code. */
class ListeningPlayerState(
    initial: ListeningPresentation = ListeningPresentation(),
    private val forceListenOnly: () -> Boolean = { false },
    private val onResized: (PlayerSize) -> Unit = {},
) {
    var presentation by mutableStateOf(initial)

    private var transition = 0L

    /** Collapse is only a UI action, not a speed/mode change. */
    fun collapse() {
        ++transition
        presentation = presentation.copy(collapsed = true)
        onResized(PlayerSize.MINI)
    }

    /** Explicitly return to the book; a recording without a transcript remains audio-only. */
    fun returnToPage(): Boolean {
        ++transition
        val forced = forceListenOnly()
        presentation = presentation.copy(collapsed = true, listenOnly = forced)
        onResized(PlayerSize.MINI)
        return !forced
    }

    suspend fun expand(
        listenOnly: Boolean = presentation.listenOnly || forceListenOnly(),
        stillWanted: () -> Boolean = { true },
        settlePlace: suspend () -> Unit,
    ) {
        if (!stillWanted()) return
        val ticket = ++transition
        // Entering Listen only disposes the navigator and its pending scroll capture.
        if (listenOnly) settlePlace()
        if (ticket != transition || !stillWanted()) return
        presentation = presentation.copy(listenOnly = listenOnly, collapsed = false)
        onResized(presentation.size)
    }
}
