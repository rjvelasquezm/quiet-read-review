package com.quietpixel.readiumlab

import android.net.Uri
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
import org.readium.r2.shared.publication.services.isProtected
import org.readium.r2.shared.publication.services.isRestricted
import java.io.File

/** JVM Android-framework simulation of the real Android store and Readium opener.
 * Not physical Android, not SAF picker UI, not WebView or audio.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class RealBookParserTest {
    @Test fun actualLocalLibraryOpensIndependentBooks() = runBlocking {
        val context=RuntimeEnvironment.getApplication()
        FixtureStore.ensure(context)
        val original=FixtureStore.shelf.value.first{it.sample}.id
        val initial=FixtureStore.open(context,original)
        try{
            assertEquals("A Laboratory of Small Decisions",initial.metadata.title)
            assertTrue(initial.readingOrder.size>=2)
            assertFalse(initial.isRestricted)
        }finally{initial.close()}
        val root=File(System.getProperty("quiet.externalFixtures") ?: error("Fixture path missing"))
        val english=File(root,"Reminiscences.epub")
        val spanish=File(root,"Ifigenia.epub")
        assertTrue("Authorized official test books not bundled; download from publisher before test",english.isFile&&spanish.isFile)
        val eHash=EpubArchive.hash(english.toPath());val sHash=EpubArchive.hash(spanish.toPath())
        val previously=FixtureStore.shelf.value.map{it.id}.toSet()
        val a=FixtureStore.import(context,Uri.fromFile(english))
        val b=FixtureStore.import(context,Uri.fromFile(spanish))
        // Test still demands fresh import when absent, but a prior test may already have imported the fixture.
        assertEquals(eHash in previously,a.duplicate);assertEquals(sHash in previously,b.duplicate)
        assertNotEquals(a.book.id,b.book.id)
        assertEquals(eHash,a.book.id);assertEquals(sHash,b.book.id)
        for(id in listOf(a.book.id,b.book.id)){
            val pub=FixtureStore.open(context,id)
            try{
                assertTrue(pub.readingOrder.isNotEmpty())
                assertFalse(pub.isProtected);assertFalse(pub.isRestricted)
                var verified=false
                for(link in pub.readingOrder.take(12)){
                    val base=pub.locatorFromLink(link)?:continue
                    val resource=pub.get(link)?:continue
                    val paras=try{SourceResolver.paragraphs(resource.read().getOrElse{byteArrayOf()})}finally{resource.close()}
                    for(para in paras.filter{it.length>120}){
                        val preview=para.substring(40,90).trim()
                        val locator=base.copy(text=Locator.Text(highlight=preview))
                        val result=SourceResolver.selected(id,pub,locator)?:continue
                        val prior=SourceResolver.preceding(id,pub,locator)?:continue
                        assertEquals(preview,result.exactText)
                        assertTrue(prior.before.paragraph<result.paragraph||prior.before.end<=result.start)
                        verified=true;break
                    }
                    if(verified)break
                }
                assertTrue("Could not resolve any precise prior excerpt for this edition",verified)
                println("Readium publication opened and exact preceding source verified: ${pub.metadata.title}; ${pub.readingOrder.size} reading-order resources")
            }finally{pub.close()}
            FixtureStore.select(context,id)
            assertEquals(id,FixtureStore.state.value.bookId)
        }
        assertTrue(FixtureStore.import(context,Uri.fromFile(english)).duplicate)
        assertEquals(previously+eHash+sHash,FixtureStore.shelf.value.map{it.id}.toSet())
    }
}
