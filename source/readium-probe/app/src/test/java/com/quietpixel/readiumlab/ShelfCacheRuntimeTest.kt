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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ShelfCacheRuntimeTest{
    @Test fun realLocalCoverAndAuthorPersistAndCorruptionRebuildsWithoutMutatingTheEpub()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val odd=android.graphics.Bitmap.createBitmap(641,17,android.graphics.Bitmap.Config.ARGB_8888)
        val encoded=java.io.ByteArrayOutputStream().use{out->assertTrue(odd.compress(android.graphics.Bitmap.CompressFormat.PNG,100,out));out.toByteArray()}
        val bounded=ShelfMetadata.thumbnail(encoded)
        assertNotNull(bounded);assertTrue(bounded!!.width<=320&&bounded.height<=320)
        val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-shelf-cover.epub")
        val book=FixtureStore.import(app,Uri.fromFile(fixture)).book
        val stamp=ShelfMetadataCache.stamp(book)!!
        assertNull(ShelfMetadataCache.read(app,book,stamp))
        val actual=FixtureStore.shelfDetails(app,book.id)
        assertTrue(actual.author.isNotBlank());assertNotNull(actual.cover)
        val cached=ShelfMetadataCache.read(app,book,stamp)
        assertNotNull("Warm cache should contain parsed author and thumbnail",cached)
        assertEquals(actual.author,cached!!.author)
        assertEquals(actual.cover!!.width,cached.cover!!.width)
        assertEquals(actual.cover.height,cached.cover.height)
        assertNotNull(FixtureStore.snapshot(book.id))
        assertNull(ShelfMetadataCache.read(app,book,stamp.copy(modified=stamp.modified+1)))
        val file=File(app.noBackupFilesDir,"shelf-metadata-v1/${book.id}.meta")
        assertTrue(file.isFile)
        file.writeText("broken cache bytes")
        assertNull(ShelfMetadataCache.read(app,book,stamp))
        val rebuilt=FixtureStore.shelfDetails(app,book.id)
        assertEquals(actual.author,rebuilt.author);assertNotNull(rebuilt.cover);assertNotNull(ShelfMetadataCache.read(app,book,stamp))
        assertArrayEquals(fixture.readBytes(),book.file.readBytes())
    }
    @Test fun cacheEvictsOnlyDispensableEntriesAndKeepsLatestDisplayMetadata(){
        val app=RuntimeEnvironment.getApplication()
        val original=File(app.cacheDir,"dummy-epub-metadata-only").apply{writeText("synthetic local file")}
        fun edition(i:Int)=FixtureStore.Book(i.toString(16).padStart(64,'0'),"Synthetic",original,File(app.cacheDir,"unused-journal"))
        for(i in 1..258){
            val b=edition(i);ShelfMetadataCache.write(app,b,ShelfMetadataCache.stamp(b)!!,ShelfMetadata.Detail("Author $i",null))
        }
        val dir=File(app.noBackupFilesDir,"shelf-metadata-v1")
        assertTrue(dir.listFiles().orEmpty().count{it.name.endsWith(".meta")}<=256)
        val newest=edition(258)
        assertEquals("Author 258",ShelfMetadataCache.read(app,newest,ShelfMetadataCache.stamp(newest)!!)?.author)
        assertEquals("synthetic local file",original.readText())
    }
}
