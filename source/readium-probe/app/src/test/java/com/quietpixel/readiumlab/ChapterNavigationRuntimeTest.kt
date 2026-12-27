package com.quietpixel.readiumlab

import android.app.Activity
import android.net.Uri
import android.view.View
import androidx.fragment.app.FragmentActivity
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
class ChapterNavigationRuntimeTest {
    private fun fixture(name:String)=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/"+name)
    @Test fun realReadiumAuthoredNestedContentsResolvesLocalChapterTargets() = runBlocking {
        val context=RuntimeEnvironment.getApplication()
        val nested=FixtureStore.import(context,Uri.fromFile(fixture("quiet-nested-toc.epub")))
        val pub=FixtureStore.open(context,nested.book.id)
        try{
            val c=ChapterCatalog.read(pub)
            assertTrue(c.authored)
            assertEquals(listOf("The unopened notebook","A marked observation","The revealed answer"),c.entries.map{it.label})
            assertEquals(listOf(0,1,0),c.entries.map{it.depth})
            assertTrue("Exact first fragment retained",c.entries.first().locator.toJSON().toString().contains("begin"))
            assertTrue("Exact nested fragment retained",c.entries[1].locator.toJSON().toString().contains("return"))
            assertEquals(0,ChapterCatalog.current(c,c.entries.first().locator))
            assertEquals(c.entries[1],ChapterCatalog.adjacent(c,c.entries.first().locator,1))
            assertEquals(c.entries[2],ChapterCatalog.adjacent(c,c.entries[1].locator,1))
            assertNull(ChapterCatalog.adjacent(c,c.entries.last().locator,1))
            assertEquals(c.entries[1],ChapterCatalog.adjacent(c,c.entries.last().locator,-1))
            val spine=pub.readingOrder.map{it.href.toString().substringBefore('#')}.toSet()
            assertTrue(c.entries.all{it.locator.href.toString().substringBefore('#') in spine})
            val fallback=ChapterCatalog.read(pub,emptyList())
            assertFalse(fallback.authored)
            assertEquals(pub.readingOrder.size,fallback.entries.size)
            val laterOnly=ChapterCatalog.read(pub,pub.tableOfContents.filter{it.href.toString().contains("two.xhtml")})
            assertEquals(1,laterOnly.entries.size)
            assertEquals(laterOnly.entries.single(),ChapterCatalog.adjacent(laterOnly,c.entries.first().locator,1))
        }finally{pub.close()}
    }
    @Test fun systemBackRequiresDeliberateLibraryConfirmation(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            val shelf=MainActivity::class.java.getDeclaredField("shelfOpen").apply{isAccessible=true}
            // Select the reader navigation state without requiring a real Readium WebView in this JVM.
            shelf.setBoolean(activity,false)
            activity.onBackPressedDispatcher.onBackPressed()
            val first=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(first)
            assertFalse("Back itself must not open the library",shelf.getBoolean(activity))
            first.getButton(android.content.DialogInterface.BUTTON_NEGATIVE).performClick()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertFalse("Stay here retains reading state",shelf.getBoolean(activity))
            activity.onBackPressedDispatcher.onBackPressed()
            val second=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            second.getButton(android.content.DialogInterface.BUTTON_POSITIVE).performClick()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertTrue("Explicit confirmation opens the library",shelf.getBoolean(activity))
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun narrowLargeTextReaderChromeKeepsExplicitControlsInsideScreen(){
        val oldQualifiers=RuntimeEnvironment.getQualifiers()
        val oldScale=RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setQualifiers("w320dp-h640dp")
        RuntimeEnvironment.setFontScale(1.5f)
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            val title=MainActivity::class.java.getDeclaredField("title").apply{isAccessible=true}.get(activity) as android.widget.TextView
            title.text="An extremely long book title that must not displace either navigation button"
            val density=activity.resources.displayMetrics.density
            val width=(320*density).toInt()
            for(name in listOf("header","readingToolbar")){
                val row=MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}.get(activity) as android.widget.LinearLayout
                row.visibility=View.VISIBLE
                row.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec((48*density).toInt(),View.MeasureSpec.EXACTLY))
                row.layout(0,0,width,row.measuredHeight)
                var last=0
                for(i in 0 until row.childCount){
                    val child=row.getChildAt(i)
                    assertTrue(child.left>=last&&child.right<=width)
                    if(child is android.widget.Button)assertTrue("Touchable control shrink: "+child.contentDescription,
                        child.width>=Math.round(48*density)-1)
                    last=child.right
                }
            }
            assertFalse(title.isClickable)
        }finally{
            controller.pause().stop().destroy()
            RuntimeEnvironment.setQualifiers(oldQualifiers)
            RuntimeEnvironment.setFontScale(oldScale)
        }
    }
    @Test fun nativeChapterPanelRoutesOnlyChosenItemAndReturnsToBook(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get()
            var back=0
            val picked=mutableListOf<Int>()
            val panel=ContentsPanel(activity,{back++},{picked.add(it)})
            activity.setContentView(panel)
            panel.show("Sample",listOf(ContentsPanel.Row("First",0),ContentsPanel.Row("Nested chapter",1),ContentsPanel.Row("Last",0)),1,true)
            val width=360;val height=700
            panel.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
            panel.layout(0,0,width,height)
            assertEquals(3,panel.chapterList.adapter.count)
            val row=panel.chapterList.adapter.getView(1,null,panel.chapterList)
            assertEquals("Nested chapter, current chapter",row.contentDescription)
            assertTrue(panel.chapterList.performItemClick(row,1,panel.chapterList.adapter.getItemId(1)))
            assertEquals(listOf(1),picked);assertEquals(0,back)
            assertTrue(panel.backButton.performClick());assertEquals(1,back)
            assertEquals(listOf(1),picked)
            panel.show("No authored contents",listOf(ContentsPanel.Row("Section 1",0)),0,false)
            assertEquals(1,panel.chapterList.adapter.count)
        }finally{controller.pause().stop().destroy()}
    }
}
