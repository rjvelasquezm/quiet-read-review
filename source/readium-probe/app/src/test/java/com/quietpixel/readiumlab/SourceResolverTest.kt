package com.quietpixel.readiumlab
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.getOrElse

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class SourceResolverTest {
    private val book="a".repeat(64)
    @Test fun exactSourceAndStrictlyPriorExcerpt(){
        val markup="""<html><body><p>First paragraph establishes enough context.</p><p>One sentence <em>is here</em>. Next sentence changes everything.</p><aside><p>Future spoiler aside.</p></aside><p hidden>Invisible secret.</p><p>Third paragraph.</p></body></html>"""
        val para=SourceResolver.paragraphs(markup.toByteArray())
        assertEquals(3,para.size)
        val match=SourceResolver.match(book,0,para,"Next sentence changes everything.",null,null)!!
        assertEquals(1,match.paragraph)
        assertEquals("Next sentence changes everything.",match.exactText)
        val prior=SourceResolver.prior(para,match)!!
        assertEquals("One sentence is here.",prior.before.exactText)
        assertTrue(prior.before.end<=match.start)
        assertNull(SourceResolver.match(book,0,para,"Future spoiler",null,null))
        assertNull(SourceResolver.match(book,0,para,"Invisible secret.",null,null))
        assertNull(SourceResolver.match(book,0,para,"sentence changes everything. Third",null,null))
        val first=SourceResolver.match(book,0,para,"First paragraph establishes enough context.",null,null)!!
        assertNull(SourceResolver.prior(para,first))
        val duplicate=listOf("A long lead-in. Repeated.", "Another lead-in. Repeated.")
        assertNull(SourceResolver.match(book,0,duplicate,"Repeated.",null,null))
        assertEquals(1,SourceResolver.match(book,0,duplicate,"Repeated.","Another lead-in.",null)!!.paragraph)
        assertNull(SourceResolver.match("bad",0,para,"Third paragraph.",null,null))
    }
    @Test fun differingFutureEndingsDoNotChangeStrictEarlierTextAndRewindBlocksOldSource(){
        val prefix="The gate was open but she knocked."
        val turn="Someone waited in the hall."
        val a=SourceResolver.paragraphs("<html><body><p>$prefix</p><p>$turn</p><p>The future ending A.</p></body></html>".toByteArray())
        val b=SourceResolver.paragraphs("<html><body><p>$prefix</p><p>$turn</p><p>Completely different ending B.</p></body></html>".toByteArray())
        val bookB="b".repeat(64)
        val currentA=SourceResolver.match(book,0,a,turn,null,null)!!
        val currentB=SourceResolver.match(bookB,0,b,turn,null,null)!!
        val prevA=SourceResolver.prior(a,currentA)!!.before
        val prevB=SourceResolver.prior(b,currentB)!!.before
        assertEquals(prefix,prevA.exactText)
        assertEquals(prevA.exactText,prevB.exactText)
        assertTrue(SourceResolver.isBefore(prevA,currentA))
        assertFalse(SourceResolver.isBefore(prevA,currentB))
        val rewound=SourceResolver.match(book,0,a,prefix,null,null)!!
        assertFalse(SourceResolver.isBefore(prevA,rewound))
        val later=SourceResolver.match(book,0,a,"The future ending A.",null,null)!!
        assertFalse(SourceResolver.isBefore(later,currentA))
        assertNull(SourceResolver.prior(a,rewound))
    }
    @Test fun actualReadiumResourceAndExactLocator()=runBlocking{
        val context=RuntimeEnvironment.getApplication();FixtureStore.ensure(context)
        val id=FixtureStore.shelf.value.first{it.sample}.id
        val pub=FixtureStore.open(context,id)
        try{
            val link=pub.readingOrder.first()
            val base=pub.locatorFromLink(link)!!
            val res=pub.get(link)!!
            val paras=try{SourceResolver.paragraphs(res.read().getOrElse{error(it.toString())})}finally{res.close()}
            val paragraph=paras.firstOrNull{it.length>40}?:error("Missing fixture paragraph")
            val target=paragraph.substringAfter(' ').take(25)
            val locator=base.copy(text=Locator.Text(highlight=target))
            val match=SourceResolver.selected(id,pub,locator)
            assertNotNull(match)
            assertEquals(target.trim(),match!!.exactText)
            assertNull(SourceResolver.selected(id,pub,base.copy(text=Locator.Text(highlight="Not present 88333"))))
        }finally{pub.close()}
    }
}
