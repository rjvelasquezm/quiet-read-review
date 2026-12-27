package com.quietpixel.readiumlab

import org.junit.Assert.*
import org.junit.Test

class NarrationQualityTest {
    @Test fun manualSwipeCommitsOnlyActualPageAfterRelease(){
        val a=ManualReadAlongTurn.Page("chapter",0);val b=ManualReadAlongTurn.Page("chapter",1)
        val g=ManualReadAlongTurn();g.begin(a);g.drag();assertNull(g.update(b));assertEquals(b,g.release());assertFalse(g.pending());assertNull(g.update(b))
        g.begin(a);g.drag();assertNull(g.release());assertNull(g.update(a));assertEquals(b,g.update(b));assertFalse(g.pending())
    }
    @Test fun tapOrUnchangedDragDoesNotSeek(){
        val a=ManualReadAlongTurn.Page("chapter",0);val b=ManualReadAlongTurn.Page("chapter",1)
        val g=ManualReadAlongTurn();g.begin(a);assertNull(g.release());assertNull(g.update(b))
        g.begin(a);g.drag();assertNull(g.update(a));assertNull(g.release());g.cancel();assertNull(g.update(b))
    }
    @Test fun exactPageBreakSplitsSourceWithoutLostWords(){
        val text="This paragraph crosses the rendered page and now the reader sees the rest of this sentence."
        val b=PageSpeechBoundary(2,"now the reader sees","and "," the rest")
        val parts=PageSpeechMatch.split(text,"en",listOf(b))
        assertEquals(listOf("This paragraph crosses the rendered page and","now the reader sees the rest of this sentence."),parts.map{text.substring(it.start(),it.end())})
        assertEquals(text.filterNot{it.isWhitespace()},parts.joinToString(""){text.substring(it.start(),it.end()).filterNot{c->c.isWhitespace()}})
    }
    @Test fun normalizedQuoteRetainsOriginalOffsetAndRejectsAmbiguousDuplicates(){
        assertEquals(7,PageSpeechMatch.find("Before\nnew   page begins here",PageSpeechBoundary(1,"new page begins","","")))
        assertNull(PageSpeechMatch.find("same quote here. same quote here.",PageSpeechBoundary(1,"same quote here","","")))
    }
    @Test fun pageQuoteSpanningUtterancesUsesContextualExactTailOnly(){
        val source="The woman walked across the quiet square before morning"
        val b=PageSpeechBoundary(2,"before morning arrived again","walked across the quiet square "," later")
        assertEquals(source.indexOf("before"),PageSpeechMatch.find(source,b))
        assertNull(PageSpeechMatch.find("An unrelated sentence before morning",b))
    }
    @Test fun trimsOnlyLongModelEdgeQuietAndPreservesInternalSilence(){
        val sr=10000;val samples=ShortArray(sr*2)
        for(i in 4000..7999)samples[i]=2000
        for(i in 10000..14999)samples[i]=2000
        val trimmed=PcmAudio.trimModelEdges(samples,sr,"Sentence.")
        assertEquals(13800,trimmed.size) // keep 100ms attack, 180ms terminal release.
        assertEquals(1000,trimmed.indexOfFirst{it!=0.toShort()})
        assertEquals(2000,trimmed.sliceArray(5000 until 7000).count{it==0.toShort()})
        assertEquals(1800,trimmed.size-1-trimmed.indexOfLast{it!=0.toShort()})
        val tiny=ShortArray(200){100};assertSame(tiny,PcmAudio.trimModelEdges(tiny,sr,"Tiny."))
    }
}
