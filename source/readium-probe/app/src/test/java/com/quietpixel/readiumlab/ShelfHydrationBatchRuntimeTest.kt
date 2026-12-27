package com.quietpixel.readiumlab

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ShelfHydrationBatchRuntimeTest{
    private fun views(v:View):Sequence<View> = sequence{
        yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))
    }
    private fun idle(ms:Long=0){
        val looper=shadowOf(Looper.getMainLooper())
        if(ms==0L)looper.idle()else looper.idleFor(ms,TimeUnit.MILLISECONDS)
    }
    @Test fun realNativeShelfCoalesces100HydrationsWithoutLosingRowsFilterOrTouchTarget(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get()
            val selected=mutableListOf<String>()
            val panel=LibraryPanel(activity,{selected+=it},{},{},{})
            activity.setContentView(panel)
            val entries=(0 until 100).map{LibraryPanel.Entry("id$it","Título $it",hidden=it==99)}.toMutableList()
            var loading=true
            panel.books(entries,null,loading)
            val first=views(panel).filterIsInstance<Button>().single{it.tag=="id0"}
            var renders=0
            val batch=ShelfHydrationBatch({true},{renders++;panel.books(entries.toList(),null,loading)})
            entries[0]=entries[0].copy(author="Lucía Álvarez")
            batch.changed()
            assertEquals(1,renders)
            assertSame(first,views(panel).filterIsInstance<Button>().single{it.tag=="id0"})
            for(i in 1 until 99){
                entries[i]=entries[i].copy(author="Lucía Álvarez")
                batch.changed()
            }
            assertEquals(1,renders)
            // Explicit user search is immediate; upcoming author metadata does
            // not lock the controls or switch the selected edition.
            panel.searchField.setText("lucia alvarez")
            assertEquals(listOf("id0"),views(panel).filterIsInstance<Button>().mapNotNull{it.tag as? String}.filter{it.startsWith("id")}.toList())
            entries[99]=entries[99].copy(author="Lucía Álvarez")
            loading=false
            batch.changed()
            batch.finish()
            assertEquals(2,renders)
            idle(200)
            assertEquals(2,renders)
            val visible=views(panel).filterIsInstance<Button>().filter{(it.tag as? String)?.startsWith("id")==true}.toList()
            assertEquals(99,visible.size)
            assertFalse(visible.any{it.tag=="id99"})
            assertSame(first,visible.single{it.tag=="id0"})
            visible.single{it.tag=="id40"}.performClick()
            assertEquals(listOf("id40"),selected)
            assertTrue(views(panel).filterIsInstance<TextView>().any{it.text.toString()=="99 matches"})
            panel.searchField.setText("not found")
            assertTrue(views(panel).filterIsInstance<TextView>().any{it.text.toString()=="No matching books"})
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun pendingHydrationRespectsExplicitFavoriteFilterAuthorSortAndQuery(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get()
            val chosen=mutableListOf<String>()
            val panel=LibraryPanel(activity,{chosen+=it},{},{},{},organize={})
            activity.setContentView(panel)
            val entries=(0 until 30).map{LibraryPanel.Entry("row$it","Title $it",organization=ShelfOrganization.State(favorite=it%2==0))}.toMutableList()
            var loading=true
            panel.books(entries,null,loading)
            val batch=ShelfHydrationBatch({true},{panel.books(entries.toList(),null,loading)})
            entries[0]=entries[0].copy(author="Zulu")
            batch.changed()
            entries[2]=entries[2].copy(author="Álpha Author")
            entries[3]=entries[3].copy(author="Álpha Author")
            batch.changed()
            fun choose(button:Button,label:String){
                button.performClick()
                val dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                val at=(0 until dialog.listView.adapter.count).first{dialog.listView.adapter.getItem(it).toString()==label}
                dialog.listView.performItemClick(dialog.listView,at,at.toLong())
                idle()
            }
            choose(panel.filterButton,"Favorites")
            choose(panel.sortButton,"Author")
            panel.searchField.setText("alpha")
            assertTrue(views(panel).filterIsInstance<TextView>().any{it.text.toString()=="Looking up book authors…"})
            idle(100)
            fun ids()=views(panel).filterIsInstance<Button>().mapNotNull{it.tag as? String}.filter{it.startsWith("row")}.toList()
            assertEquals(listOf("row2"),ids())
            val first=views(panel).filterIsInstance<Button>().single{it.tag=="row2"}
            entries[4]=entries[4].copy(author="Álpha Zebra")
            loading=false;batch.changed();batch.finish()
            assertEquals(listOf("row2","row4"),ids())
            assertEquals("Favorites",panel.filterButton.text.toString())
            assertEquals("Sort · Author",panel.sortButton.text.toString())
            assertEquals("alpha",panel.searchField.text.toString())
            assertSame(first,views(panel).filterIsInstance<Button>().single{it.tag=="row2"})
            first.performClick();assertEquals(listOf("row2"),chosen)
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun identicalShelfSnapshotDoesNotRecreateTheCoverDrawable(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get()
            val panel=LibraryPanel(activity,{},{},{},{})
            activity.setContentView(panel)
            val cover=android.graphics.Bitmap.createBitmap(8,12,android.graphics.Bitmap.Config.ARGB_8888)
            val entry=LibraryPanel.Entry("edition","Title",author="Author",cover=cover)
            panel.books(listOf(entry),null,false)
            val row=views(panel).filterIsInstance<Button>().single{it.tag=="edition"}
            val drawable=row.compoundDrawablesRelative[0]
            assertNotNull(drawable)
            panel.books(listOf(entry.copy()),null,false)
            assertSame(drawable,row.compoundDrawablesRelative[0])
            panel.books(listOf(entry.copy(percent=42)),null,false)
            assertSame(row,views(panel).filterIsInstance<Button>().single{it.tag=="edition"})
            assertTrue(row.text.toString().contains("42%"))
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun timerPublishesPendingMetadataEvenIfNextParseIsSlowAndFinishIsImmediate(){
        var renders=0
        val batch=ShelfHydrationBatch({true},{renders++})
        batch.changed();assertEquals(1,renders)
        idle(10)
        batch.changed();assertEquals(1,renders)
        idle(89);assertEquals(1,renders)
        idle(1);assertEquals(2,renders)
        idle(10);batch.changed();assertEquals(2,renders)
        batch.finish();assertEquals(3,renders)
        idle(500);assertEquals(3,renders)
    }
    @Test fun retiredOrCanceledShelfCannotPublishOldTimerAfterReopen(){
        var oldCurrent=true
        var oldRenders=0
        val old=ShelfHydrationBatch({oldCurrent},{oldRenders++})
        old.changed();old.changed();assertEquals(1,oldRenders)
        oldCurrent=false // generation invalidated even before its cancellation finally runs
        idle(100);assertEquals(1,oldRenders)
        old.cancel()
        var newRenders=0
        val fresh=ShelfHydrationBatch({true},{newRenders++})
        fresh.changed();fresh.changed()
        assertEquals(1,newRenders)
        fresh.cancel()
        idle(300);assertEquals(1,newRenders);assertEquals(1,oldRenders)
        old.changed();old.finish();assertEquals(1,oldRenders)
    }
    @Test fun actualActivityHydratesRealDistinctEditionsAndFinalAuthorSearchOnWarmCache()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        app.getSharedPreferences("quiet-library",Context.MODE_PRIVATE).edit().putBoolean("shelf-open",true).commit()
        val original=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-shelf-cover.epub")
        val expected=mutableSetOf<String>()
        // Distinct local copies of a synthetic EPUB supplied in the repository;
        // ZIP comments differ, authored title/author/cover and data are unchanged.
        repeat(12){n->
            val clone=File(app.cacheDir,"shelf-batch-$n.epub")
            ZipFile(original).use{zip->ZipOutputStream(clone.outputStream()).use{out->
                out.setComment("Distinct synthetic edition $n")
                for(e in zip.entries().toList()){
                    val entry=ZipEntry(e.name)
                    if(e.name=="mimetype"){entry.method=ZipEntry.STORED;entry.size=e.size;entry.compressedSize=e.size;entry.crc=e.crc}
                    out.putNextEntry(entry)
                    zip.getInputStream(e).use{it.copyTo(out)}
                    out.closeEntry()
                }
            }}
            val book=FixtureStore.import(app,Uri.fromFile(clone)).book
            assertTrue(expected.add(book.id))
            val detail=FixtureStore.shelfDetails(app,book.id)
            assertEquals("Lucía Álvarez",detail.author);assertNotNull(detail.cover)
        }
        val activeBefore=FixtureStore.state.value.bookId
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            val panel=views(activity.window.decorView).filterIsInstance<LibraryPanel>().single()
            panel.searchField.setText("lucia alvarez")
            val loadedField=MainActivity::class.java.getDeclaredField("shelfLoaded").apply{isAccessible=true}
            val jobField=MainActivity::class.java.getDeclaredField("shelfDetailsJob").apply{isAccessible=true}
            var final=false
            val until=System.nanoTime()+TimeUnit.SECONDS.toNanos(30)
            while(System.nanoTime()<until){
                idle(25)
                @Suppress("UNCHECKED_CAST") val loaded=loadedField.get(activity) as Set<String>
                val found=views(panel).filterIsInstance<Button>().mapNotNull{it.tag as? String}.filter{it in expected}.toSet()
                if(loaded.containsAll(expected)&&found==expected&&(jobField.get(activity) as Job?)?.isActive!=true){final=true;break}
                Thread.sleep(20)
            }
            assertTrue("Actual shelf should finish hydrating and show every author match",final)
            assertEquals(activeBefore,FixtureStore.state.value.bookId)
            val matches=views(panel).filterIsInstance<Button>().filter{(it.tag as? String)?.let(expected::contains)==true}.toList()
            assertEquals(12,matches.size)
            assertTrue(matches.all{it.text.toString().contains("Lucía Álvarez")&&it.compoundDrawablesRelative[0]!=null})
            // Robolectric process may retain other authored editions from earlier
            // fixture tests. Assert our exact twelve plus truthful total shown.
            val allKnown=FixtureStore.shelf.value.mapTo(mutableSetOf()){it.id}
            val shown=views(panel).filterIsInstance<Button>().count{(it.tag as? String)?.let(allKnown::contains)==true}
            assertTrue(shown>=12)
            assertTrue(views(panel).filterIsInstance<TextView>().any{it.text.toString()=="$shown matches"})
            // Real Activity cover repair: move the exact target outside the clipped
            // viewport, evict it from the bounded decoded cache, then scroll to it.
            panel.measure(View.MeasureSpec.makeMeasureSpec(480,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1000,View.MeasureSpec.EXACTLY))
            panel.layout(0,0,480,1000);idle(100)
            val scroll=views(panel).filterIsInstance<android.widget.ScrollView>().single()
            scroll.scrollTo(0,0);idle(100)
            val viewport=android.graphics.Rect();assertTrue(scroll.getGlobalVisibleRect(viewport))
            val target=matches.first{row->
                val rect=android.graphics.Rect()
                !row.getGlobalVisibleRect(rect)||!android.graphics.Rect.intersects(viewport,rect)
            }
            val targetId=target.tag as String
            val coverCache=MainActivity::class.java.getDeclaredField("shelfThumbnails").apply{isAccessible=true}.get(activity) as ShelfCoverCache
            repeat(60){coverCache.record("test-only-pressure-$it",android.graphics.Bitmap.createBitmap(2,2,android.graphics.Bitmap.Config.ARGB_8888))}
            assertFalse("Offscreen cover must actually be evicted",targetId in coverCache.snapshot())
            val render=MainActivity::class.java.getDeclaredMethod("renderShelfRows").apply{isAccessible=true}
            render.invoke(activity)
            assertNull(target.compoundDrawablesRelative[0])
            panel.measure(View.MeasureSpec.makeMeasureSpec(480,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(1000,View.MeasureSpec.EXACTLY))
            panel.layout(0,0,480,1000);idle(100)
            val targetPos=IntArray(2);target.getLocationInWindow(targetPos)
            val scrollPos=IntArray(2);scroll.getLocationInWindow(scrollPos)
            // Stall the actual local record gate, then background the Activity
            // before the restored cover returns. No retired worker can render it.
            val recordGate=FixtureStore::class.java.getDeclaredField("recordMutex").apply{isAccessible=true}.get(FixtureStore) as kotlinx.coroutines.sync.Mutex
            recordGate.lock()
            try{
                scroll.scrollTo(0,targetPos[1]-scrollPos[1]+scroll.scrollY)
                idle(100)
                val retired=MainActivity::class.java.getDeclaredField("shelfCoverRepairJob").apply{isAccessible=true}.get(activity) as Job?
                assertTrue("Actual visible-cover worker is waiting for the locked store",retired?.isActive==true)
                controller.pause().stop()
                idle(200)
                assertTrue(retired!!.isCancelled)
                assertFalse(targetId in coverCache.snapshot())
            }finally{recordGate.unlock()}
            idle(100)
            assertFalse(targetId in coverCache.snapshot())
            controller.restart().start().resume().visible()
            // Foreground layout (or an unchanged viewport re-publication) should
            // enqueue a replacement repair at the same exact scroll position.
            idle(100)
            // Robolectric may resize the Activity window on restart. Recompute the
            // actual row position rather than assuming the previous synthetic layout.
            target.getLocationInWindow(targetPos);scroll.getLocationInWindow(scrollPos)
            scroll.scrollTo(0,targetPos[1]-scrollPos[1]+scroll.scrollY);idle(100)
            val targetRect=android.graphics.Rect()
            assertTrue("Target actually in clipped viewport, scrollY=${scroll.scrollY}, target=${targetPos.toList()}, scroll=${scrollPos.toList()}, childHeight=${scroll.getChildAt(0).height}, viewportHeight=${scroll.height}",target.getGlobalVisibleRect(targetRect)&&scroll.getGlobalVisibleRect(viewport)&&android.graphics.Rect.intersects(targetRect,viewport))
            var restored=false
            val repairUntil=System.nanoTime()+TimeUnit.SECONDS.toNanos(20)
            while(System.nanoTime()<repairUntil){
                idle(25)
                if(targetId in coverCache.snapshot()&&target.compoundDrawablesRelative[0]!=null){restored=true;break}
                Thread.sleep(20)
            }
            assertTrue("Scrolling to the exact evicted edition restores its real local cover (viewport=${MainActivity::class.java.getDeclaredField("shelfCoverRepairJob").apply{isAccessible=true}.get(activity)}, missing=${coverCache.missing()}, cached=${targetId in coverCache.snapshot()})",restored)
            assertSame(target,views(panel).filterIsInstance<Button>().single{it.tag==targetId})
            assertEquals(activeBefore,FixtureStore.state.value.bookId)
            assertTrue(coverCache.snapshot().size<=48)
            panel.searchField.setText("nonexistent")
            assertTrue(views(panel).filterIsInstance<TextView>().any{it.text.toString()=="No matching books"})
        }finally{controller.pause().stop().destroy()}
    }
}
