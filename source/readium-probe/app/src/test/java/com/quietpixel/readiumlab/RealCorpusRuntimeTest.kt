package com.quietpixel.readiumlab

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Separate, officially downloaded public-domain EPUB corpus; not bundled in the APK. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class RealCorpusRuntimeTest{
    private data class Item(val name:String,val sha:String,val title:String,val phrase:String)
    private val corpus=listOf(
        Item("DonQuijote3.epub","9a40acbbc8e640fa0fdc51a057ab3905676d404c4ba44090184098d4d8244fc0","Quijote","molinos de viento"),
        Item("DonQuijote2.epub","0609e0b6ca462bfcf7d0c3798f67e542664198c10b403ed3764fb0ba8213c8b9","Quijote","molinos de viento"),
        Item("AliceRackham3.epub","8fc0e5991b8d9b94d70c06026d804e80852e766554ca162bd4fbba2dc093b605","Alice","White Rabbit"),
        Item("Darwin6.epub","734ab06f61101728b42982d6032a440eb79c051f02d4a8456bbe34ea6cb293d0","Origin of Species","natural selection")
    )
    @Test fun fourOfficialEpubsAcrossTwoFormatsImportParseSearchAndKeepDistinctOriginalBytes()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val dir=File(requireNotNull(System.getProperty("quiet.externalFixtures")))
        val ids=mutableSetOf<String>()
        for(item in corpus){
            val source=File(dir,item.name)
            assertTrue("Run fetch-public-corpus.sh before this suite: ${item.name}",source.isFile)
            assertEquals(item.sha,EpubArchive.hash(source.toPath()))
            val imported=FixtureStore.import(app,Uri.fromFile(source))
            assertEquals(item.sha,imported.book.id)
            assertTrue(ids.add(imported.book.id))
            assertArrayEquals(source.readBytes(),imported.book.file.readBytes())
            val pub=FixtureStore.open(app,imported.book.id)
            try{
                assertTrue("Real title ${item.name}",pub.metadata.title.orEmpty().contains(item.title,ignoreCase=true))
                assertTrue("Authored sections ${item.name}",pub.readingOrder.isNotEmpty())
                assertTrue("Metadata ${item.name}",pub.metadata.authors.isNotEmpty())
                val chapters=ChapterCatalog.read(pub)
                assertTrue("Chapter navigation ${item.name}",chapters.entries.isNotEmpty())
                val first=BookSearch.find(pub,item.phrase,3)
                assertTrue("Local full-text search ${item.name}",first.hits.isNotEmpty())
                assertTrue(BookPositions.read(pub).entries.isNotEmpty())
            }finally{pub.close()}
            assertTrue(FixtureStore.import(app,Uri.fromFile(source)).duplicate)
        }
        assertEquals(4,ids.size)
        assertTrue(FixtureStore.shelf.value.count{it.id in ids}==4)
    }
}
