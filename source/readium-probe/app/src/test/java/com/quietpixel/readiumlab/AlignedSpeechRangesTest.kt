package com.quietpixel.readiumlab
import org.junit.Test
import org.junit.Assert.*
class AlignedSpeechRangesTest {
    @Test fun pageBoundaryDoesNotChangeSynthesisSegmentAndEventUsesActualMark(){
        val s="One two three four five six seven eight nine ten eleven twelve."
        val marks=Regex("\\w+").findAll(s).mapIndexed{i,m->SpeechAlignment.Mark(m.range.first,m.range.last+1,i*100)}.toList()
        val p=PageSpeechBoundary(2,"five six seven eight","","")
        val seg=SpeechSegments.contextual(s,"en",300).single()
        val events=AlignedSpeechRanges.events(s,seg,marks,listOf(p))
        val b=events.single{it.page==2}
        assertEquals(400,b.frame);assertEquals("five",s.substring(b.start,b.start+4))
        assertTrue(s.substring(b.start,b.end).startsWith(p.quote))
        assertEquals(s.length,seg.end())
    }
    @Test fun contextSeekPreservesOriginalSamplesAndExactFrames(){
        val a=ShortArray(2000){it.toShort()}
        val clip=SupertonicNarrator.Clip(a,1000,listOf(SpeechAlignment.Mark(0,4,100),SpeechAlignment.Mark(5,8,500),SpeechAlignment.Mark(9,13,1000)))
        val sought=clip.fromWord(5)!!
        assertEquals(450,sought.samples[0].toInt());assertEquals(5,sought.marks.first().start())
        assertEquals(50,sought.marks.first().frame());assertEquals(550,sought.marks.last().frame())
        assertNull(clip.fromWord(6))
    }
    @Test fun boundedCacheIsBookAndVoiceScoped(){
        val cache=ContextAudioCache(maxEntries=1)
        val clip=SupertonicNarrator.Clip(ShortArray(100){100},1000,listOf(SpeechAlignment.Mark(0,3,10)))
        val k=ContextAudioCache.Key("a","one","en",1f,0,LocalBackend.BUNDLED)
        cache.adopt("a");cache.put(k,clip);assertSame(clip,cache.get(k))
        assertNull(cache.get(k.copy(speed=1.1f)));assertNull(cache.get(k.copy(bookId="b")))
        val k2=k.copy(source="two");cache.put(k2,clip);assertNull(cache.get(k));assertSame(clip,cache.get(k2))
        cache.adopt("b");assertNull(cache.get(k2))
    }
}
