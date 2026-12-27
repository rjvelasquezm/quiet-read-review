package com.quietpixel.readiumlab

import org.junit.Assert.*
import org.junit.Test

class StoryTextTest{
    private val ps=listOf("CHAPTER I","Mr. Holmes sat down. He said nothing for a while.","“Well?” I asked.","He looked up. The rain had stopped. He looked up.","* * *","Morning came late to Baker Street.")
    @Test fun repeatedWordsAreSettledByContextOrProgressionAndOtherwiseRefused(){
        assertEquals(Place(2,3,36),StoryText.locate(2,ps,"He","The rain had stopped. "," looked up."))
        assertEquals(Place(2,3,0),StoryText.locate(2,ps,"He","I asked."," looked up. The rain"))
        assertNull(StoryText.locate(2,ps,"He looked up",null,null))
        assertEquals(Place(2,3,36),StoryText.locate(2,ps,"He looked up",null,null,0.8))
        assertNull(StoryText.locate(2,ps,"absent",null,null,0.5));assertNull(StoryText.locate(2,ps," ",null,null))
    }
    @Test fun aSavedPlaceCanBeVerifiedEvenWhenThePageBeginsWithAVeryCommonWord(){
        val many=(1..150).map{"In year $it the keeper wrote of the sea and the weather that came with it."}
        val p=many[90];val o=p.indexOf("the");val after=p.substring(o+3)
        val id="a".repeat(64);val before=p.substring(0,o)
        assertNull(SourceResolver.matchRange(id,0,many,"the",before,after))
        val (q,rest)=StoryText.phrase("the",after)
        assertEquals("the"+after,q+rest);assertTrue(q.length in 48..70)
        val s=SourceResolver.match(id,0,many+List(1){"the end"},q,before,rest)
        assertEquals("a line repeated 150 times is still refused",null,s)
        val real=many.mapIndexed{i,x->if(i==90)"In year 91 the keeper lost the lamp and found it again on the rocks below." else x}
        val r=real[90];val at=r.indexOf("the");val (q2,rest2)=StoryText.phrase("the",r.substring(at+3))
        assertEquals(90,SourceResolver.matchRange(id,0,real,q2,r.substring(0,at),rest2)!!.paragraph)
        assertEquals("dog." to "",StoryText.phrase("dog.",""))
    }
    @Test fun titlesDoNotEndASentence(){
        assertEquals(2,StoryText.sentences(ps[1]).size)
        assertEquals(1,StoryText.sentences("Dijo la Sra. Pérez que no vendría.").size)
    }
    @Test fun lastLinesEndExactlyAtThePlaceAndNeverShowLaterWords(){
        val at=Place(2,3,14)
        val t=StoryText.lastLines(ps,at)!!
        assertTrue(t,t.endsWith("He looked up."));assertFalse(t.contains("rain"));assertFalse(t.contains("CHAPTER"));assertTrue(t.contains("Mr. Holmes sat down"))
        assertNull(StoryText.lastLines(ps,Place(2,1,0)))
        val long=StoryText.lastLines(listOf("word ".repeat(400).trim()),Place(0,0,1500),max=320)!!
        assertTrue(long.length in 100..321)
    }
    @Test fun lastLinesDoNotCrossASceneBreakOnceThereIsText(){
        assertEquals("Morning came",StoryText.lastLines(ps,Place(2,5,12)))
    }
    @Test fun verseIsQuotedWholeNotMistakenForTitles(){
        val v=listOf("CHAPTER II","A Song","Upon the shore I lay","And heard the water sing","Of all the ships that sail away","And all the bells that ring.")
        val t=StoryText.lastLines(v,Place(0,5,28))!!
        assertTrue(t,"And heard the water sing\nOf all the ships that sail away\nAnd all the bells that ring." in t);assertFalse("CHAPTER" in t)
    }
    @Test fun nextLinesStartWithTheSentenceBeingRead(){
        val t=StoryText.nextLines(ps,Place(2,1,25))!!
        assertTrue(t,t.startsWith("He said nothing"));assertTrue(t.length<=221)
    }
    @Test fun aStretchPrefersAChapterEndThenASceneBreakThenAQuietParagraph(){
        val p="x".repeat(498)+"."
        fun chapter(n:Int,vararg breaks:Int)=(0 until n).map{if(it in breaks)"* * *" else p}
        assertEquals(StoryText.Pause.CHAPTER,StoryText.stretch(chapter(12),Place(0,0,0),5000)!!.kind)
        val scene=StoryText.stretch(chapter(60,13),Place(0,0,0),5000)!!
        assertEquals(StoryText.Pause.SCENE,scene.kind);assertEquals(12,scene.stop.para)
        val plain=StoryText.stretch(chapter(60),Place(0,0,0),5000)!!
        assertEquals(StoryText.Pause.PARAGRAPH,plain.kind);assertEquals(5000,plain.chars)
        assertNull(StoryText.stretch(ps,Place(0,99,0),5000))
    }
    @Test fun mentionsStopAtThePlaceAndMatchWholeWords(){
        val c=listOf("Ann came in.","Anna left. Ann stayed.","Ann died at sea.")
        assertEquals(listOf("Ann came in.","Ann stayed."),StoryText.mentions(0,c,"Ann",Place(0,2,0),9,false).map{it.text})
        assertEquals("Ann stayed.",StoryText.mentions(0,c,"Ann’s",Place(0,2,4),1,true).single().text)
    }
    @Test fun jumpsAndSkimmingAreNotReading(){
        val t=ReadingTrail();fun p(n:Int)=Place(0,0,n)
        t.moved(p(0),0,null)
        assertTrue(t.moved(p(1000),50_000,1000))
        assertFalse(t.moved(p(9000),100_000,8000));assertFalse(t.moved(p(9800),101_000,800))
        assertFalse(t.moved(p(500),140_000,null));assertTrue(t.moved(p(1500),190_000,1000))
        assertEquals(listOf(p(0) to p(1500)),t.ranges)
        assertTrue("an hour of listening counts",t.moved(p(50_000),3_790_000,48_500,true))
    }
    @Test fun checksRefuseInventedNamesOtherLanguagesAndCutOffText(){
        val src="Elizabeth walked to Netherfield with Jane, who was ill with a cold after the rain."
        fun ok(s:String,code:String="en")=StoryPrompts.accept(s,src,code,400)
        assertNotNull(ok("Elizabeth walks to Netherfield because Jane is ill with a cold. After the rain she stays with Jane."))
        assertNull(ok("Elizabeth walks to Netherfield, where Darcy is staying with the family."))
        assertNull(ok("Wickham is ill with a cold and Elizabeth walks to the house."))
        assertNull(ok("Elizabeth camina a Netherfield porque la joven está enferma con el resfriado."))
        assertNull(ok("Elizabeth walks to Netherfield because Jane is ill and the"))
        assertNull(ok("See https://example.com for the story of Jane and Elizabeth."))
        assertNotNull(StoryPrompts.accept("Don Quijote sale de la aldea con su caballo. Busca aventuras en el campo.","Don Quijote salió de la aldea en su caballo a buscar aventuras por el campo.","es",400))
        assertNull(StoryPrompts.accept("Don Quijote sale de la aldea. Dulcinea espera en el castillo con su padre.","Don Quijote salió de la aldea en su caballo a buscar aventuras por el campo.","es",400))
    }
}
