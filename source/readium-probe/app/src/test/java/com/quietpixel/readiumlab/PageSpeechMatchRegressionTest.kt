package com.quietpixel.readiumlab

import org.junit.Assert.*
import org.junit.Test

/** Exact offset, ambiguity, and context regression tests. Viewport geometry
 * and note-boundary production JavaScript are exercised separately against
 * the pinned Readium CSS by verify-page-probe-host.py. */
class PageSpeechMatchRegressionTest {
    @Test fun lateOffsetInLongAuthoredBlockIsOriginalUtf16Position() {
        val prefix = "Earlier authored words are not selected. ".repeat(4000)
        val source = prefix + "UniqueLateWord marks this passage. The story continues."
        assertTrue(prefix.split(' ').size > 18000)
        val b = PageSpeechBoundary(700, "UniqueLateWord marks this passage.",
            prefix.takeLast(55), " The story continues.")
        val found = PageSpeechMatch.find(source, b)
        assertEquals(prefix.length, found)
        assertEquals("UniqueLateWord", source.substring(requireNotNull(found)).substringBefore(' '))
    }

    @Test fun contradictoryContextRejectsUniqueQuoteInEarlierUtterance() {
        val target = PageSpeechBoundary(12, "the same four words",
            "The later chapter passage begins with ", " and its distinct continuation.")
        assertNull(PageSpeechMatch.find(
            "The earlier chapter passage begins with the same four words and an unrelated ending.", target))
        val expected = "The later chapter passage begins with the same four words and its distinct continuation."
        assertEquals(expected.indexOf("the same four words"), PageSpeechMatch.find(expected, target))
    }

    @Test fun bothAvailableContextsMustAgreeAndOverlapsRemainAmbiguous() {
        val quote = "identical visible phrase now"
        val before = "The actual selected sentence says "
        val after = " and the exact continuation."
        val wrong = before + quote + " and an unrelated continuation."
        val correct = before + quote + after
        val source = "$wrong $correct"
        val target = PageSpeechBoundary(2, quote, before, after)
        assertEquals(source.lastIndexOf(quote), PageSpeechMatch.find(source, target))
        assertNull(PageSpeechMatch.find("echo echo echo", PageSpeechBoundary(1,"echo echo","","")))
    }

    @Test fun contextualQuoteAfterInlineNoteMatchesRealReadiumTextWithoutStitching() {
        // Readium 3.4 includes the reference text in its emitted segment. The
        // browser's page quote after that boundary must rely on actual prose,
        // not synthesize a phrase across the marker.
        val source = "The first part ends. 77 Actual continuation belongs to this page and the next line."
        val quote = "Actual continuation belongs to"
        val b = PageSpeechBoundary(4,quote," "," this page and the next line.")
        val at = requireNotNull(PageSpeechMatch.find(source,b))
        assertEquals(source.indexOf(quote), at)
        assertEquals(quote,source.substring(at,at+quote.length))
        assertNull(PageSpeechMatch.find(source,PageSpeechBoundary(4,"ends. Actual continuation","","")))
    }

    @Test fun invisibleDiscretionaryCharactersAndCollapsedWhitespaceKeepExactOffset() {
        // Readium removes soft hyphen and zero-width spaces during extraction.
        val source = "Earlier  \ncooperative\u00a0words remain here."
        val quote = "co\u00adoper\u200bative words remain"
        val b = PageSpeechBoundary(5,quote,"Earlier"," here.")
        val at = requireNotNull(PageSpeechMatch.find(source,b))
        assertEquals(source.indexOf("cooperative"),at)
        assertEquals("cooperative\u00a0words remain",source.substring(at).substringBefore(" here."))
        // If source still has discretionary characters, its raw UTF-16 start
        // remains the true position rather than an index in normalized text.
        val raw = "Earlier\u200b   co\u00adoperative words remain here."
        assertEquals(raw.indexOf("co\u00adoperative"), PageSpeechMatch.find(raw,b))
    }
}
