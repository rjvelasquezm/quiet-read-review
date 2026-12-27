package com.quietpixel.readiumlab

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.*
import org.readium.r2.shared.publication.services.content.*
import org.readium.r2.shared.util.*
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.epub.EpubParser
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.zip.*

/** Assertion-based adaptation of Claude's independent 0.64 reproduction.
 * Real Readium 3.4 parser and production tokenizer/matcher, not fake utterances.
 * Browser geometry separately verifies the exact same markup and quote inputs. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class ReviewMarkupTest {
    private suspend fun epub(body:String):Publication {
        val f=File.createTempFile("review-markup",".epub",RuntimeEnvironment.getApplication().cacheDir)
        ZipOutputStream(f.outputStream()).use{z->
            fun put(n:String,s:String){z.putNextEntry(ZipEntry(n));z.write(s.toByteArray());z.closeEntry()}
            put("mimetype","application/epub+zip")
            put("META-INF/container.xml","""<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="c.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            put("c.opf","""<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="i">x</dc:identifier><dc:title>t</dc:title><dc:language>en</dc:language></metadata><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="a"/></spine></package>""")
            put("a.xhtml","""<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" xml:lang="en" lang="en"><head><title>t</title></head><body>$body</body></html>""")
        }
        val c=RuntimeEnvironment.getApplication();val h=DefaultHttpClient()
        val a=AssetRetriever(c.contentResolver,h).retrieve(f.toUrl(isDirectory=false)).getOrElse{error(it.toString())}
        return PublicationOpener(EpubParser(h),emptyList()).open(a,allowUserInteraction=false).getOrElse{error(it.toString())}
    }
    private suspend fun utterances(p:Publication,l:Locator):List<String>{
        val tk=TextContentTokenizer(language=Language("en"),overrideContentLanguage=false,textTokenizerFactory={NarrationPassageTokenizer(it)})
        val it=requireNotNull(p.content(l)).iterator()
        val r=mutableListOf<String>()
        while(true){val e=it.nextOrNull()?:break
            for(t in tk.tokenize(e))if(t is Content.TextElement)r+=t.segments.map{s->s.text}.filter{s->s.any{c->c.isLetterOrDigit()}}}
        return r
    }
    private fun base(p:Publication)=requireNotNull(p.locatorFromLink(p.readingOrder[0]))
    private suspend fun markup(body:String, target:PageSpeechBoundary,expected:String, following:String?=null){
        val filler=(1..40).joinToString(""){"<p>Ordinary following paragraph number $it.</p>"}
        val p=epub(body+filler)
        try {
            val utterances=utterances(p,target.iteratorLocator(base(p)))
            val hit=utterances.withIndex().firstNotNullOfOrNull { (i,text)->PageSpeechMatch.find(text,target)?.let{i to it} }
            assertNotNull("Cannot find visible target ${target.quote}; first SDK utterances=${utterances.take(4)}",hit)
            val (idx,offset)=requireNotNull(hit)
            assertTrue("Wrong start in ${utterances[idx]}",utterances[idx].substring(offset).startsWith(expected))
            if(following!=null)assertTrue("Expected contiguous following source; ${utterances.drop(idx).take(3)}",utterances.drop(idx+1).first().trimStart().startsWith(following))
        } finally {p.close()}
    }
    @Test fun headingWithBreakStartsFirstLine()=runBlocking{
        markup("<h2>Chapter One<br/>The Boy at the Gate</h2><p>Text follows here.</p>",
            PageSpeechBoundary(0,"Chapter One","","","body > h2:nth-of-type(1)",startFromResourceBeginning=true),"Chapter One","The Boy at the Gate")
    }
    @Test fun singleLetterLineIsReadable()=runBlocking{
        markup("<h2>I<br/>The Boy at the Gate</h2><p>Text follows here.</p>",
            PageSpeechBoundary(0,"I","","","body > h2:nth-of-type(1)",startFromResourceBeginning=true),"I","The Boy at the Gate")
    }
    @Test fun shortOpeningVerseStartsAtFirstLine()=runBlocking{
        markup("<p>Nevermore.<br/>\nAnd the raven, never flitting,<br/>\nstill is sitting</p>",
            PageSpeechBoundary(0,"Nevermore.","","","body > p:nth-of-type(1)",startFromResourceBeginning=true),"Nevermore.","And the raven, never flitting,")
    }
    @Test fun sceneBreakSelectsFollowingProse()=runBlocking{
        markup("<p>* * *</p><p>He woke before the bell had finished ringing.</p>",
            PageSpeechBoundary(0,"He woke before the",""," bell had finished ringing.","body > p:nth-of-type(2)"),"He woke before the bell")
    }
    @Test fun languageRunAndDropCapMatchRealContent()=runBlocking{
        markup("<p><i lang=\"fr\" xml:lang=\"fr\">Bonjour,</i> said the old man, and closed the door.</p>",
            PageSpeechBoundary(0,"Bonjour,","","","body > p:nth-of-type(1)"),"Bonjour,","said the old man")
        markup("<p><span style=\"float:left;font-size:3em\">T</span>he traveler arrived at dawn.</p>",
            PageSpeechBoundary(0,"The traveler arrived at",""," dawn.","body > p:nth-of-type(1)"),"The traveler arrived at dawn.")
    }
    @Test fun duplicatePhraseStartsSecondOccurrenceAcrossUtterances()=runBlocking{
        val sentences=listOf("He said nothing more that evening.","The lamp burned low.","Rain fell on the roof.","A dog barked twice.","The clock struck ten.","She closed the book.",
            "Morning came slowly.","The road was empty.","He said nothing more that evening.","Then the letter arrived.")
        val source=sentences.joinToString(" ");val p=epub("<p>$source</p>")
        try {
            val at=source.lastIndexOf("He said")
            val b=PageSpeechBoundary(0,"He said nothing more",source.substring(at-55,at),source.substring(at+20,minOf(source.length,at+75)),"body > p:nth-of-type(1)")
            val utterances=utterances(p,b.locator(base(p)))
            assertTrue(utterances.size>=2)
            assertNull("First occurrence must be rejected",PageSpeechMatch.find(utterances.first(),b))
            val i=utterances.indexOfFirst{PageSpeechMatch.find(it,b)!=null}
            assertEquals(1,i)
            val o=requireNotNull(PageSpeechMatch.find(utterances[i],b))
            assertTrue(utterances[i].substring(o).startsWith("He said nothing more that evening. Then the letter arrived."))
        } finally {p.close()}
    }
    @Test fun transportWorkaroundDoesNotDiscardVisualSelectorAndLeavesLaterHeadingScoped()=runBlocking{
        val p=epub("<p>Earlier readable first paragraph.</p><h2>Chapter One<br/>The Boy at the Gate</h2>")
        try{
            val base=base(p)
            val later=PageSpeechBoundary(1,"Chapter One","","","body > h2:nth-of-type(1)")
            assertEquals(later.selector,later.iteratorLocator(base).locations.otherLocations["cssSelector"])
            assertTrue(utterances(p,later.iteratorLocator(base)).first().startsWith("Chapter One"))
            val initial=later.copy(startFromResourceBeginning=true)
            assertEquals(initial.selector,initial.locator(base).locations.otherLocations["cssSelector"])
            assertFalse(initial.iteratorLocator(base).locations.otherLocations.containsKey("cssSelector"))
        }finally{p.close()}
    }
    @Test fun shortContradictoryContextDoesNotSelectEarlierDuplicate(){
        val b=PageSpeechBoundary(0,"He said nothing more","", " and left.")
        assertNull(PageSpeechMatch.find("He said nothing more and sat.",b))
        assertEquals(0,PageSpeechMatch.find("He said nothing more and left.",b))
        assertNull("An isolated copy cannot prove context",PageSpeechMatch.find("He said nothing more",b))
        assertNull("Decorative scene break is not a readable anchor",
            PageSpeechMatch.find("* * *",PageSpeechBoundary(0,"* * *","","")))
    }
}
