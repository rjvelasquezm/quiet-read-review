package com.quietpixel.readiumlab

import android.app.Activity
import android.net.Uri
import android.view.View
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
import org.readium.r2.shared.ExperimentalReadiumApi
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class BookSearchRuntimeTest {
    @Test fun realPublicationSearchFindsRepeatedPassagesWithoutNetwork()=runBlocking{
        val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-nested-toc.epub")
        val context=RuntimeEnvironment.getApplication()
        val opened=FixtureStore.import(context,Uri.fromFile(fixture))
        val p=FixtureStore.open(context,opened.book.id)
        try{
            val all=BookSearch.find(p,"THE STORM HAD PASSED")
            assertEquals(2,all.hits.size)
            assertFalse(all.truncated)
            assertTrue(all.hits.all{it.locator.href.toString().contains("one.xhtml")&&it.excerpt.contains("storm",ignoreCase=true)})
            val limited=BookSearch.find(p,"storm",1)
            assertEquals(1,limited.hits.size);assertTrue(limited.truncated)
            assertTrue(BookSearch.find(p,"No_such_term_123").hits.isEmpty())
            assertTrue(BookSearch.find(p,"[a-z]+").hits.isEmpty())
            val positions=BookPositions.read(p)
            assertTrue(positions.entries.isNotEmpty())
            assertTrue(positions.entries.zipWithNext().all{(a,b)->a.locations.totalProgression!!<=b.locations.totalProgression!!})
            assertNotNull(positions.indexFor(all.hits[0].locator))
            assertEquals(positions.entries.last(),positions.target(positions.entries.lastIndex))
            assertTrue(positions.label(positions.entries.first()).startsWith("Location 1 of "))
            assertNull(positions.target(-1))
            val origin=ChapterCatalog.read(p).entries.last().locator
            val anchor=ReadingDetour()
            anchor.remember(opened.book.id,origin)
            anchor.remember(opened.book.id,all.hits[0].locator)
            assertEquals(origin,anchor.target(opened.book.id))
            assertNull(anchor.target("different-edition"))
            anchor.clear()
            assertNull(anchor.target(opened.book.id))
            // Render the actual parsed snippets using native Android views; taps identify the chosen hit.
            val controller=Robolectric.buildActivity(Activity::class.java).setup()
            try{
                var chosen=-1
                val panel=BookSearchPanel(controller.get(),{},{},{chosen=it})
                controller.get().setContentView(panel)
                panel.results(all.hits,"Two matches")
                assertEquals(2,panel.list.adapter.count)
                val row=panel.list.adapter.getView(1,null,panel.list)
                assertTrue((row as android.widget.TextView).text.contains("storm",ignoreCase=true))
                assertTrue(panel.list.performItemClick(row,1,panel.list.adapter.getItemId(1)))
                assertEquals(1,chosen)
            }finally{controller.pause().stop().destroy()}
        }finally{p.close()}
    }
    @Test fun directReaderSearchAndLocationControlsFitNarrowLargeText(){
        val previous=RuntimeEnvironment.getQualifiers();val scale=RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setQualifiers("w320dp-h640dp");RuntimeEnvironment.setFontScale(1.5f)
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            val row=MainActivity::class.java.getDeclaredField("locationToolbar").apply{isAccessible=true}.get(activity) as LinearLayout
            row.visibility=View.VISIBLE
            val density=activity.resources.displayMetrics.density
            val width=Math.round(320*density);val height=Math.round(48*density)
            row.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
            row.layout(0,0,width,height)
            assertEquals(3,row.childCount)
            assertTrue((row.getChildAt(1) as Button).text.toString()=="Search")
            assertTrue((row.getChildAt(2) as Button).text.toString()=="Mark")
            for(i in 0 until row.childCount){
                val item=row.getChildAt(i)
                assertTrue(item.width>=Math.round(48*density)-1)
                assertTrue(item.right<=width)
            }
        }finally{controller.pause().stop().destroy();RuntimeEnvironment.setQualifiers(previous);RuntimeEnvironment.setFontScale(scale)}
    }
    @Test fun nativeSearchRunsOnlyOnExplicitSubmitAndBack(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val a=controller.get();val queries=mutableListOf<String>();var back=0
            val panel=BookSearchPanel(a,{back++},{queries.add(it)},{fail("unexpected selection")})
            a.setContentView(panel)
            panel.query.setText("uncertainty")
            assertTrue(queries.isEmpty());assertTrue(panel.search.performClick())
            assertEquals(listOf("uncertainty"),queries)
            panel.results(emptyList(),"No matches")
            assertEquals(0,panel.list.adapter.count)
            panel.backButton.performClick();assertEquals(1,back)
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun searchResultTraversalRetainsQueryAndExactOriginalPlaceWithCompactNativeControls()=runBlocking{
        val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-nested-toc.epub")
        val context=RuntimeEnvironment.getApplication()
        val opened=FixtureStore.import(context,Uri.fromFile(fixture))
        val id=opened.book.id
        val pub=FixtureStore.open(context,id)
        try{
            val found=BookSearch.find(pub,"THE STORM HAD PASSED")
            assertEquals(2,found.hits.size)
            val traversal=SearchTraversal()
            traversal.set(id,"THE STORM HAD PASSED",found)
            assertNull(traversal.current("different-book"))
            assertTrue(traversal.select(id,0))
            assertNull(traversal.current(id)!!.adjacent(-1))
            assertEquals(1,traversal.current(id)!!.adjacent(1))
            assertFalse(traversal.select(id,3));assertFalse(traversal.select("different-book",0))
            val origin=ReadingDetour()
            val previous=ChapterCatalog.read(pub).entries.last().locator
            origin.remember(id,previous)
            val calls=mutableListOf<String>()
            val savedQualifiers=RuntimeEnvironment.getQualifiers();val savedScale=RuntimeEnvironment.getFontScale()
            RuntimeEnvironment.setQualifiers("w320dp-h640dp");RuntimeEnvironment.setFontScale(1.5f)
            val controller=Robolectric.buildActivity(Activity::class.java).setup()
            try{
                val activity=controller.get()
                val rail=SearchResultRail(activity,{calls.add("prev")},{calls.add("list")},{calls.add("next")},{calls.add("done")})
                activity.setContentView(rail)
                rail.render(traversal.current(id),true,false)
                assertEquals(View.VISIBLE,rail.visibility)
                assertFalse(rail.previousButton.isEnabled);assertTrue(rail.nextButton.isEnabled)
                assertTrue(rail.resultsButton.text.contains("1 / 2"))
                val d=activity.resources.displayMetrics.density
                val width=Math.round(320*d);val height=Math.round(48*d)
                rail.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
                rail.layout(0,0,width,height)
                for(i in 0 until rail.childCount){val item=rail.getChildAt(i);assertTrue(item.width>=Math.round(48*d)-1);assertTrue(item.right<=width)}
                rail.nextButton.performClick();assertEquals(listOf("next"),calls)
                rail.render(traversal.current(id),true,true);assertFalse(rail.nextButton.isEnabled);assertFalse(rail.doneButton.isEnabled)
                val next=traversal.current(id)!!.adjacent(1)!!
                assertTrue(traversal.select(id,next))
                origin.remember(id,found.hits[next].locator)
                assertEquals(previous,origin.target(id))
                rail.render(traversal.current(id),true,false)
                assertTrue(rail.previousButton.isEnabled);assertFalse(rail.nextButton.isEnabled)
                assertTrue(rail.resultsButton.text.contains("2 / 2"))
                assertEquals("THE STORM HAD PASSED",traversal.current(id)!!.query)
                rail.resultsButton.performClick();rail.previousButton.performClick();rail.doneButton.performClick()
                assertEquals(listOf("next","list","prev","done"),calls)
                traversal.clear();rail.render(traversal.current(id),true,false)
                assertEquals(View.GONE,rail.visibility)
            }finally{controller.pause().stop().destroy();RuntimeEnvironment.setQualifiers(savedQualifiers);RuntimeEnvironment.setFontScale(savedScale)}
        }finally{pub.close()}
    }

}
