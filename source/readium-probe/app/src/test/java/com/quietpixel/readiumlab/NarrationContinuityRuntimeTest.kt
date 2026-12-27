package com.quietpixel.readiumlab

import org.junit.Assert.*
import kotlinx.coroutines.runBlocking
import org.readium.navigator.media.tts.TtsNavigator
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.TextContentTokenizer
import org.readium.r2.shared.publication.services.content.content
import org.robolectric.RuntimeEnvironment
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.Url
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class NarrationContinuityRuntimeTest {
    @Test fun normalAdjacentSentencesBecomeOnePrefetchablePassage(){
        val text="The traveler arrived at dawn. She opened the letter. The last line changed everything."
        val ranges=NarrationPassageTokenizer(Language("en")).tokenize(text)
        assertEquals(listOf(0..text.lastIndex),ranges)
        val phrases=SpeechSegments.narration(text,"en")
        assertEquals(listOf("The traveler arrived at dawn.","She opened the letter.","The last line changed everything."),phrases.map{text.substring(it.start(),it.end())})
    }
    @Test fun passageGroupsAreBoundedAndNeverChangeTheAuthoredText(){
        val text=(1..18).joinToString(" "){"Sentence number $it remains intact."}
        val ranges=NarrationPassageTokenizer(Language("en")).tokenize(text)
        assertEquals(3,ranges.size)
        assertEquals(text,ranges.joinToString(" "){text.substring(it)})
        assertTrue(ranges.all{it.last-it.first+1<=1200})
        val spanish="Llegó a casa temprano. Encontró una carta. ¿Qué podría significar?"
        val range=NarrationPassageTokenizer(Language("es")).tokenize(spanish).single()
        assertEquals(spanish,spanish.substring(range))
    }
    @Test fun longSentenceProducesMultipleExactPageAnchorsWithoutInventedText(){
        val long="A reader slowly follows the argument through several different pages, "+("each new detail connects to the previous idea and offers more context, ").repeat(6)+"until the final conclusion."
        val chunks=SpeechSegments.narration(long,"en")
        assertTrue(chunks.size>=3)
        assertTrue(chunks.all{it.end()-it.start()<=160})
        assertEquals(long.filterNot{it.isWhitespace()},chunks.joinToString(""){long.substring(it.start(),it.end()).filterNot{c->c.isWhitespace()}})
        val locator=Locator(href=Url("chapter.xhtml")!!,mediaType=org.readium.r2.shared.util.mediatype.MediaType.XHTML,
            text=Locator.Text(before="Earlier context. ",highlight=long,after="unreliable trailing context"))
        val anchor=SpokenAnchor.leading(locator)
        assertEquals(locator.href,anchor.href)
        assertTrue(long.startsWith(anchor.text.highlight!!))
        assertTrue(anchor.text.highlight!!.length<=48)
        assertEquals(long.substring(anchor.text.highlight!!.length).take(50),anchor.text.after)
    }
    @Test fun tappingDoesNotDetachButDeliberatePageGestureDoes(){
        val gesture=ReadAlongGesture()
        gesture.down(30f,60f)
        assertFalse(gesture.moved(31f,62f,8f));gesture.cancel()
        assertFalse(gesture.moved(500f,60f,8f))
        gesture.down(30f,60f)
        assertTrue(gesture.moved(50f,60f,8f))
        assertFalse(gesture.moved(100f,60f,8f))
    }
    @Test fun forecastMatchesAdjacentAuthoredPassageThroughActualEpubContent()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        FixtureStore.ensure(app)
        val book=FixtureStore.shelf.value.single{it.sample}
        val publication=FixtureStore.open(app,book.id)
        try{
            val link=publication.readingOrder.last()
            val start=requireNotNull(publication.locatorFromLink(link))
            val tokenizer=TextContentTokenizer(language=Language("en"),overrideContentLanguage=false,
                textTokenizerFactory={NarrationPassageTokenizer(it)})
            val iterator=requireNotNull(publication.content(start)).iterator()
            val segments=mutableListOf<Content.TextElement.Segment>()
            while(segments.size<3){
                val next=iterator.nextOrNull()?:break
                for(token in tokenizer.tokenize(next))if(token is Content.TextElement)segments.addAll(token.segments)
            }
            val first=segments.first();val second=segments[1]
            assertEquals("The return",first.text)
            assertTrue(second.text.startsWith("When she came home"))
            val loc=TtsNavigator.Location(first.locator.href,first.text,0..first.text.lastIndex,
                first.locator.text.before,first.locator.text.after,first.locator,first.locator)
            val predicted=NextNarrationPassage.find(publication,loc,LocalSettings(Language("en"),1f))
            assertEquals(second.text,predicted?.text)
            assertNull(NextNarrationPassage.find(publication,loc.copy(utterance="Wrong current passage"),LocalSettings(Language("en"),1f)))
        }finally{publication.close()}
    }
    @Test fun listenFromSelectedVisibleBlockUsesRealReadiumIteratorNotStaleBookPosition()=runBlocking{
        val app=RuntimeEnvironment.getApplication();FixtureStore.ensure(app)
        val book=FixtureStore.shelf.value.single{it.sample}
        val publication=FixtureStore.open(app,book.id)
        try{
            val tokenizer=TextContentTokenizer(language=Language("en"),overrideContentLanguage=false,
                textTokenizerFactory={NarrationPassageTokenizer(it)})
            data class Case(val resource:Int,val block:String,val quote:String,val preceding:String,val following:String,val starts:String)
            val cases=listOf(
                Case(0,"body > p:nth-of-type(1)","unlikely, not impossible. That","A trader described the investment as "," distinction mattered.","A trader described"),
                Case(1,"body > p:nth-of-type(4)","displayed an object that","the old town led down toward the river, and every shop "," seemed to belong to another century.","Every street in the old town")
            )
            for(c in cases){
                val authored=requireNotNull(publication.locatorFromLink(publication.readingOrder[c.resource]))
                // The old locator explicitly requests the end of the resource
                // and a wrong heading. It must not leak into the new start.
                val stale=authored.copy(locations=Locator.Locations(
                    fragments=listOf("chapter"),progression=1.0,position=999,
                    otherLocations=mapOf("cssSelector" to "body > h1")),text=Locator.Text(highlight="Old passage"))
                val point=PageSpeechBoundary(3,c.quote,c.preceding,c.following,c.block)
                val exact=point.locator(stale)
                assertNull(exact.locations.progression);assertTrue(exact.locations.fragments.isEmpty())
                assertEquals(c.block,exact.locations.otherLocations["cssSelector"])
                val iterator=requireNotNull(publication.content(exact)).iterator()
                val segments=mutableListOf<Content.TextElement.Segment>()
                repeat(4){
                    if(segments.isEmpty()){
                        val element=iterator.nextOrNull()?:error("No content at selected block")
                        for(token in tokenizer.tokenize(element))if(token is Content.TextElement)segments.addAll(token.segments)
                    }
                }
                val text=segments.first().text
                assertTrue("Actual first Readium utterance was $text",text.startsWith(c.starts))
                val offset=PageSpeechMatch.find(text,point)
                assertNotNull("Selected inline/visible word not resolved in real Readium text",offset)
                assertTrue(text.substring(offset!!).startsWith(c.quote))
            }
        }finally{publication.close()}
    }
    @Test fun boundedBufferPrimingFillsAvailableCapacityWithoutSpinning(){
        val pump=PcmStreamPump(ShortArray(44100){1000},4410)
        var total=0;var calls=0
        pump.fill({_,offset,count->
            assertEquals(total,offset)
            val n=minOf(count,23000-total)
            total+=n;calls++;n
        },12)
        assertEquals(23000,pump.queued())
        assertEquals(6,calls)
        assertFalse(pump.observe(10000))
        pump.fill({_,_,n->n},12)
        assertEquals(44100,pump.queued())
        assertFalse(pump.observe(44099))
        assertTrue(pump.observe(44100))
    }
}
