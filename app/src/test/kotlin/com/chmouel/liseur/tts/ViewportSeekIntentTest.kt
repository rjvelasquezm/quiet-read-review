package com.chmouel.liseur.tts

import org.junit.Assert.*
import org.junit.Test

class ViewportSeekIntentTest {
    @Test fun normalPausedSessionDoesNotSeekAutoplay() {
        val intent = ViewportSeekIntent()
        assertNull(intent.begin(false))
    }

    @Test fun successiveSwipesKeepOriginalPlayIntentAndInvalidateFirstLanding() {
        val intent = ViewportSeekIntent()
        val first = checkNotNull(intent.begin(true))
        // The original transport was frozen; its playing flag is now false.
        val next = checkNotNull(intent.begin(false))
        assertFalse(intent.owns(first))
        intent.finish(first)
        assertTrue(intent.owns(next))
        intent.finish(next)
        assertFalse(intent.pending)
    }

    @Test fun explicitPauseRevokesPendingIntentBeforeLateCallback() {
        val intent = ViewportSeekIntent()
        val first = checkNotNull(intent.begin(true))
        intent.cancel()
        assertFalse(intent.owns(first))
        assertNull(intent.begin(false))
        val later = checkNotNull(intent.begin(true))
        intent.finish(first)
        assertTrue(intent.owns(later))
    }
}
