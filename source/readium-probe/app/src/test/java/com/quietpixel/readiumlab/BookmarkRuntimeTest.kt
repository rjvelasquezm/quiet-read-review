package com.quietpixel.readiumlab

import android.app.Activity
import android.net.Uri
import android.widget.LinearLayout
import android.widget.Button
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class BookmarkRuntimeTest{
    @Test fun exactToggleAndRemovePersistWithoutTouchingAnotherMarkOrEdition()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-nested-toc.epub")
        val imported=FixtureStore.import(app,Uri.fromFile(fixture)).book
        val before=fixture.readBytes()
        val pub=FixtureStore.open(app,imported.id)
        try{
            FixtureStore.select(app,imported.id)
            val anchors=ChapterCatalog.read(pub).entries
            val first=anchors[0].locator
            val second=anchors[1].locator
            assertFalse(BookmarkPlace.same(first,second))
            assertEquals(FixtureStore.BookmarkChange.ADDED,FixtureStore.toggleBookmark(imported.id,first))
            assertEquals(FixtureStore.BookmarkChange.ADDED,FixtureStore.toggleBookmark(imported.id,second))
            val journal=FixtureJournal(imported.file,imported.journalDir)
            val saved=journal.load()!!
            assertEquals(2,saved.bookmarks.size)
            val other=saved.bookmarks[1]
            assertEquals(FixtureStore.BookmarkChange.REMOVED,FixtureStore.toggleBookmark(imported.id,first))
            val after=journal.load()!!
            assertEquals(listOf(other),after.bookmarks)
            assertEquals(first,after.locator)
            assertTrue(FixtureStore.removeBookmark(imported.id,other.id))
            assertTrue(journal.load()!!.bookmarks.isEmpty())
            assertFalse(FixtureStore.removeBookmark(imported.id,"missing-id"))
            assertArrayEquals(before,imported.file.readBytes())
        }finally{pub.close()}
    }
    @Test fun nativeBookmarkPanelSeparatesJumpAndRemoveFromBack(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val app=controller.get()
            val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-pilot-a.epub")
            val locator=runBlocking{
                val book=FixtureStore.import(app,Uri.fromFile(fixture)).book
                val pub=FixtureStore.open(app,book.id)
                try{pub.locatorFromLink(pub.readingOrder.first())!!}finally{pub.close()}
            }
            val taps=mutableListOf<String>();var back=0
            val panel=BookmarkPanel(app,{back++},{taps.add("open:$it")},{taps.add("remove:$it")})
            app.setContentView(panel)
            panel.show(listOf(FixtureJournal.Mark("a",locator,"First"),FixtureJournal.Mark("b",locator,"Second")))
            val row=panel.list.adapter.getView(0,null,panel.list) as LinearLayout
            (row.getChildAt(0) as Button).performClick()
            (row.getChildAt(1) as Button).performClick()
            assertEquals(listOf("open:b","remove:b"),taps)
            panel.backButton.performClick();assertEquals(1,back)
            panel.show(emptyList());assertEquals(0,panel.list.adapter.count)
        }finally{controller.pause().stop().destroy()}
    }
}
