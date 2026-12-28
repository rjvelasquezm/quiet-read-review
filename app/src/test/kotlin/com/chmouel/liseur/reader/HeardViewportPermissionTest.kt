package com.chmouel.liseur.reader

import com.chmouel.liseur.readaloud.ReadAloudWord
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
class HeardViewportPermissionTest {
    private val text = "A silver compass points north."
    private val place = Locator(href = Url("one.xhtml")!!, mediaType = MediaType.XHTML,
        locations = Locator.Locations(otherLocations = mapOf("cssSelector" to "#north")),
        text = Locator.Text(highlight = text))
    private val mark = ReadAloudWord(Any(), place, text, 2..7)

    @Test fun asynchronousDecorationDoesNotInvalidateSameAudibleRange() {
        val decorated = mark.copy(decoration = place.copy(text=Locator.Text(highlight="silver")))
        assertNotEquals(mark, decorated) // old full-data equality incorrectly rejected this
        assertTrue(sameHeardRange(mark, decorated))
        assertTrue(permitsHeardViewport(mark, decorated, false))
    }

    @Test fun laterMarkCanInheritOnlyExactForwardProof() {
        val next = mark.copy(sourceRange=9..15)
        assertTrue(permitsHeardViewport(mark,next,true))
        assertFalse(permitsHeardViewport(mark,next,false))
        assertFalse(permitsHeardViewport(next,mark,true))
        assertFalse(permitsHeardViewport(mark,null,true))
    }

    @Test fun staleRequestOrRepeatedOccurrenceCannotUseOldProof() {
        val next = mark.copy(sourceRange=9..15)
        assertFalse(permitsHeardViewport(mark,next.copy(requestIdentity=Any()),true))
        val other = place.copy(locations=Locator.Locations(otherLocations=mapOf("cssSelector" to "#south")))
        assertFalse(permitsHeardViewport(mark,next.copy(utterance=other),true))
    }
}
