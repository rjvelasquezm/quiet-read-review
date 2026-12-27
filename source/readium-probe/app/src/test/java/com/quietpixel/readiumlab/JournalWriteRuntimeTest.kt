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

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class JournalWriteRuntimeTest{
    @Test fun queuedSupersededSnapshotsSkipIoWithoutReorderingTheirWriterEntries(){
        val slot=LatestJournalWrite<String>()
        val tickets=(1..500).map{slot.offer("cursor-$it")}
        assertTrue(tickets.dropLast(1).all{slot.claim(it)==null})
        assertEquals("cursor-500",slot.claim(tickets.last()))
        assertNull(slot.claim(tickets.last()))
        val running=slot.offer("started");assertEquals("started",slot.claim(running))
        val pending=slot.offer("newer");assertEquals("newer",slot.claim(pending))
        assertNull(slot.claim(running))
        val first=slot.offer("same");val second=slot.offer("same")
        assertNull(slot.claim(first));assertEquals("same",slot.claim(second))
    }
    @Test fun rapidActualEditionProgressThenDurableBookmarkAndRestorePreserveLastCursorAndMarks()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-landmarks.epub")
        val book=FixtureStore.import(app,Uri.fromFile(fixture)).book
        val pub=FixtureStore.open(app,book.id)
        try{
            FixtureStore.select(app,book.id)
            val catalog=ChapterCatalog.read(pub).entries
            val first=catalog.first().locator
            val last=catalog.last().locator
            assertNotEquals(first,last)
            repeat(120){FixtureStore.position(book.id,if(it%2==0)first else last)}
            FixtureStore.position(book.id,last)
            assertEquals(last,FixtureStore.snapshot(book.id)!!.locator)
            assertEquals(FixtureStore.BookmarkChange.ADDED,FixtureStore.toggleBookmark(book.id,first))
            val journal=FixtureJournal(book.file,book.journalDir)
            val durable=journal.load()!!
            assertEquals(last,durable.locator);assertEquals(first,durable.bookmarks.single().locator)
            val before=FixtureStore.snapshot(book.id)!!
            val secondMark=FixtureJournal.Mark("new-mark",last,"A second bookmark")
            FixtureStore.applyProgress(book.id,before,first,before.marks+secondMark)
            val after=journal.load()!!
            assertEquals(first,after.locator);assertEquals(2,after.bookmarks.size)
            repeat(40){FixtureStore.position(book.id,if(it%2==0)first else last)}
            assertTrue(FixtureStore.removeBookmark(book.id,secondMark.id))
            val final=journal.load()!!
            assertEquals(last,final.locator);assertEquals(durable.bookmarks,final.bookmarks)
            assertArrayEquals(fixture.readBytes(),book.file.readBytes())
        }finally{pub.close()}
    }
}
