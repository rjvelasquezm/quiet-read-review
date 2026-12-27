package com.quietpixel.readiumlab

import org.junit.Assert.*
import org.junit.Test

class ShelfSearchIndexTest{
    @Test fun blankQueryDoesNotFoldAnyTitlesAndNonblankOnlyFoldsQueryOnce(){
        var count=0
        val index=ShelfSearchIndex{value->count++;ShelfSearchIndex.normalize(value)}
        val blank=index.tokens("   ")
        assertTrue(blank.isEmpty())
        repeat(100){assertTrue(index.matches("id$it","Título $it","Lucía Álvarez",blank))}
        assertEquals(0,count)
        val tokens=index.tokens("  LUCÍA   ÁLVAREZ  ")
        assertEquals(listOf("lucia","alvarez"),tokens);assertEquals(1,count)
        repeat(100){assertTrue(index.matches("id$it","Título $it","Lucía Álvarez",tokens))}
        assertEquals(101,count)
        val typedAgain=index.tokens("lucia  título")
        repeat(100){assertTrue(index.matches("id$it","Título $it","Lucía Álvarez",typedAgain))}
        assertEquals(102,count) // Only the new query, not 100 haystacks.
    }
    @Test fun authoredMetadataChangesAndRemovedEditionsInvalidateTheirOwnCache(){
        var folds=0
        val index=ShelfSearchIndex{v->folds++;ShelfSearchIndex.normalize(v)}
        val tokens=index.tokens("lucía")
        assertFalse(index.matches("a","Same title","",tokens))
        assertTrue(index.matches("b","Same title","Lucía",tokens))
        assertEquals(3,folds)
        assertTrue(index.matches("a","Same title","Lucía",tokens))
        assertEquals(4,folds)
        assertTrue(index.matches("b","Same title","Lucía",tokens));assertEquals(4,folds)
        assertFalse(index.matches("a","Other title","Someone",tokens));assertEquals(5,folds)
        index.retain(setOf("a"))
        assertTrue(index.matches("b","Same title","Lucía",tokens));assertEquals(6,folds)
    }
    @Test fun matchingSemanticsRemainAccentCaseInsensitiveAndAllTokensAcrossTitleAndAuthor(){
        val index=ShelfSearchIndex()
        val tokens=index.tokens("FRÍO   ÁlVAREZ  12")
        assertTrue(index.matches("a","El frío 12","Lucía Álvarez",tokens))
        assertFalse(index.matches("b","El frío 13","Lucía Álvarez",tokens))
        assertFalse(index.matches("a","El frío 12","Otro",tokens))
        assertTrue(index.matches("a","El frío 12","Lucía Álvarez",index.tokens("  ")))
        assertTrue(index.matches("a","El frío 12","Lucía Álvarez",index.tokens("alvar fr")))
    }
}
