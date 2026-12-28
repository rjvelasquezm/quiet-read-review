package com.chmouel.liseur.tts

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Url
import org.readium.r2.shared.util.mediatype.MediaType
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = android.app.Application::class)
@RunWith(RobolectricTestRunner::class)
class AudibleWordPositionTest {
    private val source = "The silver compass points north."
    private fun at(href: String = "one.xhtml", selector: String = "#south") = Locator(
        href = Url(href)!!, mediaType = MediaType.XHTML,
        locations = Locator.Locations(otherLocations = mapOf("cssSelector" to selector)),
        text = Locator.Text(highlight = source),
    )

    @Test fun repeatedWordsCannotResolveToDifferentBlockOrChapter() {
        val position = AudibleWordPosition()
        val request = Any()
        position.begin(request)
        val chosen = at()
        position.accept(request, chosen, source, at(selector="#north"), source, 11..17)
        assertNull(position.current.value)
        position.accept(request, chosen, source, at("two.xhtml"), source, 11..17)
        assertNull(position.current.value)
        position.accept(request, chosen, source, chosen, source, 11..17)
        assertEquals("compass", position.current.value!!.sourceText.substring(position.current.value!!.sourceRange))
    }

    @Test fun staleCallbackCannotPublishOrClearNewWordAfterPauseOrSeek() {
        val position = AudibleWordPosition()
        val old = Any()
        val next = Any()
        val place = at()
        position.begin(old)
        position.clear()
        position.accept(old, place, source, place, source, 11..17)
        assertNull(position.current.value)
        position.begin(next)
        position.accept(next, place, source, place, source, 11..17)
        position.clearMark(old)
        position.accept(old, place, source, place, source, 4..9)
        assertEquals(next, position.current.value!!.requestIdentity)
        assertEquals(11..17, position.current.value!!.sourceRange)
        position.clearMark(next)
        assertNull(position.current.value)
        position.accept(next, place, source, place, source, 19..24)
        assertEquals(19..24, position.current.value!!.sourceRange)
        position.clear(next)
        assertNull(position.current.value)
    }

    @Test fun invalidRangeAndWrongSourceAreRefused() {
        val position = AudibleWordPosition()
        val request = Any()
        val place = at()
        position.begin(request)
        position.accept(request, place, "The 🚀 flies.", place, "The 🚀 flies.", 5..5)
        assertNull(position.current.value)
        position.accept(request, place, source, place, source, 4..100)
        assertNull(position.current.value)
        position.accept(request, place, source, place, "Other text", 11..17)
        assertNull(position.current.value)
    }
}
