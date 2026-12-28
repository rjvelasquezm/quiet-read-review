package com.chmouel.liseur.reader

import com.chmouel.liseur.readaloud.ReadAloudWord

/** Ignore visual decoration; it arrives on a separate asynchronous path via onRange. */
internal fun sameHeardRange(a: ReadAloudWord?, b: ReadAloudWord?): Boolean {
    if (a == null || b == null) return a == null && b == null
    return sameHeardRequest(a,b) && a.sourceRange == b.sourceRange
}

private fun sameHeardRequest(a: ReadAloudWord, b: ReadAloudWord) =
    a.requestIdentity == b.requestIdentity && a.player === b.player &&
        a.utterance == b.utterance && a.sourceText == b.sourceText

/**
 * An AFTER result proves no later glyph of this same exact utterance is still
 * visible. A strictly later heard mark in that request can safely inherit that
 * forward proof before the caller's viewport/user-motion fences. BEFORE or other
 * results need the original active range. Null may be pause/seek, never advance.
 */
internal fun permitsHeardViewport(
    probed: ReadAloudWord,
    latest: ReadAloudWord?,
    afterVisibleText: Boolean,
): Boolean = latest != null && sameHeardRequest(probed,latest) &&
    (latest.sourceRange == probed.sourceRange ||
        (afterVisibleText && latest.sourceRange.first > probed.sourceRange.last))
