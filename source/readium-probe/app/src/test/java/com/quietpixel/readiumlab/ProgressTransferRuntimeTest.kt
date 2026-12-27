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
import java.io.ByteArrayInputStream

/** Real Android store and Readium parser, JVM simulated framework, not Android SAF picker. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ProgressTransferRuntimeTest {
    @Test fun exactEditionPreviewAndDurableMerge()=runBlocking {
        val context=RuntimeEnvironment.getApplication()
        FixtureStore.ensure(context)
        val book=FixtureStore.shelf.value.first{it.sample}
        val id=book.id
        val pub=FixtureStore.open(context,id)
        try{
            FixtureStore.select(context,id)
            val a=requireNotNull(pub.locatorFromLink(pub.readingOrder[0]))
            val b=requireNotNull(pub.locatorFromLink(pub.readingOrder[1]))
            FixtureStore.position(id,a)
            assertTrue(FixtureStore.bookmark(id,a))
            val original=requireNotNull(FixtureStore.snapshot(id))
            val added=FixtureJournal.Mark("new-export-mark",b,"Second chapter · niño")
            val incomingState=original.copy(locator=b,marks=original.marks+added)
            val bytes=ProgressAdapter.export(id,incomingState)
            val incoming=ProgressAdapter.read(id,ByteArrayInputStream(bytes))
            val empty=original.copy(locator=null,marks=emptyList())
            val fresh=ProgressAdapter.preview(id,pub,empty,incoming,PortableProgress.CursorChoice.USE_EXPORTED)
            assertTrue("A fresh import must navigate to the restored place",fresh.cursorChanges)
            assertEquals(b,fresh.cursor)
            val preview=ProgressAdapter.preview(id,pub,original,incoming,PortableProgress.CursorChoice.KEEP_LOCAL)
            assertEquals(a,preview.cursor)
            assertEquals(1,preview.added)
            assertEquals(original.marks.size,preview.identical)
            assertEquals(original,FixtureStore.snapshot(id)) // preview cannot write
            val restored=ProgressAdapter.preview(id,pub,original,incoming,PortableProgress.CursorChoice.USE_EXPORTED)
            assertTrue(restored.cursorChanges)
            assertEquals(b,restored.cursor)
            val result=FixtureStore.applyProgress(id,restored.expected,restored.cursor,restored.marks)
            assertFalse(result.cursorSuperseded)
            assertEquals(b,FixtureStore.snapshot(id)?.locator)
            assertEquals(original.marks+added,FixtureStore.snapshot(id)?.marks)
            val durable=FixtureJournal(book.file,book.journalDir).load()!!
            assertEquals(b,durable.locator)
            assertEquals(original.marks+added,durable.bookmarks)
            assertFalse(durable.recovered)
            try{
                FixtureStore.applyProgress(id,original,a,original.marks)
                fail("Stale preview accepted")
            }catch(expected:IllegalStateException){}
            val now=FixtureStore.snapshot(id)!!
            try{
                FixtureStore.applyProgress(id,now,a,original.marks)
                fail("Existing bookmark removed")
            }catch(expected:IllegalArgumentException){}
            assertEquals(now,FixtureStore.snapshot(id))
            val invented=b.copy(text=Locator.Text(highlight="This phrase is deliberately absent in every edition XYZQ."))
            val bad=ProgressAdapter.read(id,ByteArrayInputStream(ProgressAdapter.export(id,now.copy(locator=invented))))
            try{
                ProgressAdapter.preview(id,pub,now,bad,PortableProgress.CursorChoice.USE_EXPORTED)
                fail("Unverified excerpt accepted")
            }catch(expected:IllegalArgumentException){}
            assertEquals(now,FixtureStore.snapshot(id))
        }finally{pub.close()}
    }
}
