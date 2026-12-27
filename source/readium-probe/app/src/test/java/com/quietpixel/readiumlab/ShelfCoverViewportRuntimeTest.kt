package com.quietpixel.readiumlab

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ScrollView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ShelfCoverViewportRuntimeTest{
    private fun views(v:View):Sequence<View> = sequence{
        yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))
    }
    private fun bitmap()=Bitmap.createBitmap(8,12,Bitmap.Config.ARGB_8888)
    private fun idle()=shadowOf(Looper.getMainLooper()).idle()
    @Test fun snapshotsNeverPromoteOffscreenAndReloadOnlyKnownVisibleWithinBound(){
        val cache=ShelfCoverCache()
        val first=bitmap()
        cache.record("book0",first)
        repeat(47){cache.record("book${it+1}",bitmap())}
        repeat(10){assertSame(first,cache.snapshot()["book0"])}
        cache.record("book48",bitmap())
        assertEquals(48,cache.snapshot().size);assertFalse(cache.snapshot().containsKey("book0"))
        cache.viewport(linkedSetOf("book0","unknown","book1"))
        assertEquals(listOf("book0"),cache.missing())
        assertTrue(cache.repair("book0",first))
        assertSame(first,cache.snapshot()["book0"])
        assertTrue(cache.snapshot().containsKey("book1"))
        repeat(100){cache.record("later$it",bitmap())}
        assertEquals(48,cache.snapshot().size)
        assertSame(first,cache.snapshot()["book0"])
        assertTrue(cache.snapshot().containsKey("book1"))
        assertTrue(cache.missing().isEmpty())
        cache.viewport(setOf("book2","book3","unknown"))
        assertEquals(listOf("book2","book3"),cache.missing())
        assertFalse(cache.repair("book2",null))
        assertEquals(listOf("book3"),cache.missing())
        cache.viewport(setOf("book2","book3","unknown"))
        assertEquals(listOf("book3"),cache.missing()) // same viewport: no retry loop
        cache.viewport(setOf("book3"))
        assertFalse(cache.repair("book2",bitmap())) // stale request
        cache.clearViewport()
        assertFalse(cache.repair("book3",bitmap()));assertTrue(cache.missing().isEmpty())
        cache.viewport(setOf("book2"))
        assertEquals(listOf("book2"),cache.missing()) // explicit reopen permits retry
    }
    @Test fun nativeViewportReportsOnlyClippedRowsAndChangesOnScrollAndFilter(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup().visible()
        try{
            val a=controller.get()
            val reports=mutableListOf<Set<String>>()
            val selected=mutableListOf<String>()
            val panel=LibraryPanel(a,{selected+=it},{},{},{},viewportChanged={reports+=it})
            a.setContentView(panel)
            val entries=(0 until 70).map{LibraryPanel.Entry("row$it","Book "+it.toString().padStart(2,'0'),hidden=it==69)}
            panel.books(entries,null)
            fun layout(){
                panel.measure(View.MeasureSpec.makeMeasureSpec(480,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1000,View.MeasureSpec.EXACTLY))
                panel.layout(0,0,480,1000);idle()
            }
            layout()
            val scroll=views(panel).filterIsInstance<ScrollView>().single()
            fun actual():Set<String>{
                val clip=Rect();assertTrue(scroll.getGlobalVisibleRect(clip))
                return views(panel).filterIsInstance<Button>().filter{
                    val r=Rect();(it.tag as? String)?.startsWith("row")==true&&it.getGlobalVisibleRect(r)&&Rect.intersects(clip,r)
                }.map{it.tag as String}.toSet()
            }
            assertTrue(reports.isNotEmpty())
            assertEquals(actual(),reports.last())
            assertTrue(reports.last().isNotEmpty());assertTrue(reports.last().size<69);assertTrue("row0" in reports.last())
            val first=reports.last()
            scroll.scrollTo(0,scroll.getChildAt(0).height-scroll.height);idle()
            assertEquals(actual(),reports.last());assertNotEquals(first,reports.last())
            assertTrue("row68" in reports.last());assertFalse("row69" in reports.last())
            val count=reports.size;scroll.scrollTo(0,scroll.scrollY);idle();assertEquals(count,reports.size)
            layout();assertEquals(actual(),reports.last());assertTrue(reports.zipWithNext().all{it.first!=it.second})
            panel.searchField.setText("Book 05");layout()
            assertEquals(setOf("row5"),reports.last())
            val row=views(panel).filterIsInstance<Button>().single{it.tag=="row5"}
            row.performClick();assertEquals(listOf("row5"),selected)
            panel.visibility=View.GONE;panel.resetViewport();layout()
            val closed=reports.size;idle();assertEquals(closed,reports.size)
            panel.visibility=View.VISIBLE;layout()
            assertEquals(setOf("row5"),reports.last());assertTrue(reports.size>closed)
            panel.searchField.setText("")
            panel.layoutButton.performClick();layout()
            assertEquals(actual(),reports.last())
            assertTrue(reports.last().isNotEmpty());assertTrue(reports.last().size<69)
            scroll.scrollTo(0,scroll.getChildAt(0).height-scroll.height);idle()
            assertEquals(actual(),reports.last())
            assertTrue("row68" in reports.last());assertFalse("row69" in reports.last())
            panel.hiddenButton.performClick();layout()
            assertEquals(setOf("row69"),reports.last())
            assertFalse(views(panel).filterIsInstance<Button>().single{it.tag=="row69"}.isEnabled)
        }finally{controller.pause().stop().destroy()}
    }
}
