package com.chmouel.liseur.reader

import com.chmouel.liseur.readaloud.ReadAloudUi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import com.chmouel.liseur.reader.progress.RestorePoint
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import com.chmouel.liseur.reader.progress.ViewportTextAnchor
import kotlinx.coroutines.delay
import org.junit.Assert.assertTrue
import org.junit.Test

@org.junit.runner.RunWith(org.robolectric.RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [35], application = android.app.Application::class)
class LiveNarrationSeekTest {
    private val playing = ReadAloudUi(bookId = "book", playing = true, utterance = null)

    @Test fun userTurnsAndJumpsSeek() {
        assertTrue(shouldSeekLiveNarration(NavigatorPositionEvent.READER_MOVEMENT, playing, "book"))
        assertTrue(shouldSeekLiveNarration(NavigatorPositionEvent.LOCAL_JUMP, playing, "book"))
    }

    @Test fun automaticMovesDoNotSeek() {
        for (event in NavigatorPositionEvent.entries.filterNot { it.retargetsNarration }) {
            assertFalse(event.name, shouldSeekLiveNarration(event, playing, "book"))
        }
    }

    @Test fun pausedOtherBookAndTranslatedSessionsDoNotRestart() {
        val move = NavigatorPositionEvent.READER_MOVEMENT
        assertFalse(shouldSeekLiveNarration(move, null, "book"))
        assertFalse(shouldSeekLiveNarration(move, playing.copy(playing = false), "book"))
        assertFalse(shouldSeekLiveNarration(move, playing.copy(translated = true), "book"))
        assertFalse(shouldSeekLiveNarration(move, playing, "different-book"))
    }

    @Test fun pauseDuringFinalWebViewLookupCannotStartAudio() = runTest {
        val gate = NarrationStartGate()
        val request = gate.begin()
        val startedLookup = CompletableDeferred<Unit>()
        val finishLookup = CompletableDeferred<Locator>()
        var actualStarts = 0
        val start = async {
            startReadAloudIfCurrent(
                startingPoint = { startedLookup.complete(Unit); finishLookup.await() },
                isCurrent = { gate.owns(request) },
                start = { actualStarts++ },
            )
        }
        startedLookup.await()
        gate.cancel()
        finishLookup.complete(Locator(href = Url("chapter.xhtml")!!, mediaType = MediaType.XHTML))
        assertFalse(start.await())
        assertEquals(0, actualStarts)
        assertNull(gate.pending)
    }

    @Test fun newerSeekWinsEvenIfEarlierWebViewCallbackFinishesLast() = runTest {
        val gate = NarrationStartGate()
        val earlier = gate.begin()
        val firstLookup = CompletableDeferred<Unit>()
        val finishFirst = CompletableDeferred<Locator>()
        val old = Locator(href = Url("old.xhtml")!!, mediaType = MediaType.XHTML)
        val new = Locator(href = Url("new.xhtml")!!, mediaType = MediaType.XHTML)
        val starts = mutableListOf<Locator>()
        val earlierStart = async {
            startReadAloudIfCurrent(
                startingPoint = { firstLookup.complete(Unit); finishFirst.await() },
                isCurrent = { gate.owns(earlier) },
                start = { starts += it },
            )
        }
        firstLookup.await()
        gate.cancel()
        val latest = gate.begin()
        assertFalse(gate.owns(earlier))
        gate.finish(earlier)
        assertTrue(gate.owns(latest))
        assertTrue(startReadAloudIfCurrent({ new }, { gate.owns(latest) }, { starts += it }))
        gate.finish(latest)
        finishFirst.complete(old)
        assertFalse(earlierStart.await())
        assertEquals(listOf(new), starts)
    }

    @Test fun fragmentSeekWaitCoversReadiumUnacknowledgeableDestination() {
        val moves = IssuedMoves()
        val from = RestorePoint("chapter.xhtml", .1, false)
        moves.issue(from, IssuedMoves.Destination("chapter.xhtml", null, "subheading"), nowMs = 0L)
        moves.onPosition(RestorePoint("chapter.xhtml", .2, false), nowMs = 10L)
        assertEquals(IssuedMoves.NONE, moves.mark(2_000L))
        assertTrue(moves.mark(NARRATION_SEEK_REST_MS - 300L) != IssuedMoves.NONE)
    }

    @Test fun pausedResumeRequiresFreshVisibleUtteranceAndSameSession() {
        val utterance = Locator(href = Url("chapter.xhtml")!!, mediaType = MediaType.XHTML)
        val paused = playing.copy(playing = false, utterance = utterance)
        assertFalse(canResumeVisibleNarration(paused, paused, visible = false))
        assertTrue(canResumeVisibleNarration(paused, paused, visible = true))
        assertFalse(canResumeVisibleNarration(paused, paused.copy(playing = true), visible = true))
        assertFalse(canResumeVisibleNarration(paused, paused.copy(bookId = "another-book"), visible = true))
    }

    @Test fun liveNarrationRefusesAnAnchorFromAReplacedOrDifferentResource() {
        val native = Locator(href = Url("text/chapter.xhtml")!!, mediaType = MediaType.XHTML)
        val other = Locator(href = Url("text/next.xhtml")!!, mediaType = MediaType.XHTML)
        val anchor = ExactLocatorAnchor.mark(native, ViewportTextAnchor("#paragraph-2", "previous ", "word", " and after"))
        val correctUrl = "https://readium_package/text/chapter.xhtml"
        val otherUrl = "https://readium_package/text/next.xhtml"
        fun accepts(captured: Locator, current: Locator = native, beforeUrl: String = correctUrl,
                    afterUrl: String = correctUrl, sameView: Boolean = true) =
            SpokenPassage.acceptsVisibleCapture(native, captured, current, beforeUrl, afterUrl, sameView)
        assertTrue(accepts(anchor))
        assertFalse(accepts(anchor, beforeUrl = otherUrl))
        assertFalse(accepts(anchor, afterUrl = otherUrl))
        assertFalse(accepts(anchor, current = other))
        assertFalse(accepts(anchor, sameView = false))
        assertFalse(accepts(native)) // failed JavaScript capture cannot fall back to a coarse native locator
        assertFalse(accepts(ExactLocatorAnchor.mark(other, ViewportTextAnchor("#paragraph-2", "", "word", ""))))
    }

    @Test fun boundedViewportRetryWaitsForMatchingRenderedResource() = runTest {
        val native = Locator(href = Url("text/chapter.xhtml")!!, mediaType = MediaType.XHTML)
        val anchor = ExactLocatorAnchor.mark(native, ViewportTextAnchor("#p", "", "word", ""))
        var attempts = 0
        val ready = awaitOpeningPlace(
            awaitRest = {},
            wanted = { true },
            capture = { if (++attempts == 3) anchor else null },
            settle = { delay(100) },
            timeoutMillis = 900L,
        )
        assertEquals(anchor, ready)
        assertEquals(3, attempts)
        val absent = awaitOpeningPlace(
            awaitRest = {},
            wanted = { true },
            capture = { null },
            settle = { delay(100) },
            timeoutMillis = 900L,
        )
        assertNull(absent)
    }
}
