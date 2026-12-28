package com.chmouel.liseur.tts

import org.junit.Assert.*
import org.junit.Test

class AudibleWordMarkTest {
    private fun raw(word: String, s: Int, e: Int, a: Float, b: Float) = RawNativeWordMark(word,s,e,a,b)
    @Test fun nativeGlobalFramesAcrossChunksFromActualPixelTrace() {
        val text = "When the light went out, nobody moved, because the harbor master had already warned us not to cross the gangway in the dark."
        val m = NativeWordMarkMapper(text)
        val first = m.chunk(listOf(raw(text.substring(32,38),32,38,1.8f,2.115f)),0,61800,24000)
        val second = m.chunk(listOf(raw(text.substring(39,46),39,46,2.875f,3.25f)),61800,121200,24000)
        assertEquals(43200, first.single().startFrame)
        assertEquals(69000, second.single().startFrame)
        assertEquals(39 until 46, second.single().sourceRange)
        assertEquals(WordMarkProvenance.NATIVE_ESTIMATE, second.single().provenance)
        assertNull(audibleWordAt(second,68999))
        assertEquals(second.single(),audibleWordAt(second,69000))
    }
    @Test fun chunkRelativeTimeAndMalformedFramesRejected() {
        val m = NativeWordMarkMapper("Hi again")
        assertTrue(m.chunk(listOf(raw("again",3,8,.3f,.7f)),24000,24000,24000).isEmpty())
        assertTrue(m.chunk(listOf(raw("again",3,8,1.3f,2.1f)),24000,24000,24000).isEmpty())
        assertTrue(m.chunk(listOf(raw("again",3,8,Float.NaN,1.7f)),24000,24000,24000).isEmpty())
    }
    @Test fun utf8ByteOffsetsAccentsAndSupplementaryCodepoint() {
        val m = NativeWordMarkMapper("Á🙂 árbol")
        // A accent 2 bytes, emoji 4, space 1; árbol starts at byte 7,
        // at UTF16 index4, after the intact surrogate pair.
        val a = m.chunk(listOf(raw("árbol",7,13,.2f,.5f)),0,24000,24000)
        assertEquals(4 until 9,a.single().sourceRange)
    }
    @Test fun utf16OrModifiedUtf8MismatchFailsClosed() {
        val m=NativeWordMarkMapper("Á🙂 árbol")
        assertTrue(m.chunk(listOf(raw("árbol",4,9,.2f,.5f)),0,24000,24000).isEmpty())
        assertTrue(m.chunk(listOf(raw("árbol",9,15,.2f,.5f)),0,24000,24000).isEmpty())
        assertTrue(m.chunk(listOf(raw("arbol",7,13,.2f,.5f)),0,24000,24000).isEmpty())
    }
    @Test fun duplicateWordsUseExactOccurrenceAndRejectRewind() {
        val m=NativeWordMarkMapper("red red blue")
        val marks=m.chunk(listOf(raw("red",0,3,.1f,.2f),raw("red",4,7,.3f,.4f)),0,24000,24000)
        assertEquals(4 until 7,audibleWordAt(marks,7200)?.sourceRange)
        assertTrue(m.chunk(listOf(raw("red",0,3,1.1f,1.2f)),24000,24000,24000).isEmpty())
    }
    @Test fun marksOnlyWhenHeadInsideInterval() {
        val mark=AudibleWordMark(3..6,100,200)
        for (frame in listOf(0,99,200,1000)) assertNull(audibleWordAt(listOf(mark),frame))
        assertEquals(mark,audibleWordAt(listOf(mark),100))
        assertEquals(mark,audibleWordAt(listOf(mark),199))
    }
    @Test fun progressivePublishesMarksWithPcmAndKeepsThemWhenHeld() {
        val progressive=ProgressiveSpeech()
        val one=AudibleWordMark(0..2,10,100)
        val two=AudibleWordMark(4..6,120,200)
        progressive.append(ByteArray(200),listOf(one))
        assertTrue(progressive.hasFirst)
        assertEquals(listOf(one),progressive.wordMarks)
        progressive.append(ByteArray(200),listOf(two));progressive.finish()
        assertEquals(listOf(one,two),progressive.wordMarks)
        progressive.append(ByteArray(2),listOf(AudibleWordMark(8..9,220,240)))
        assertEquals(listOf(one,two),progressive.wordMarks)
    }
}
