package com.quietpixel.readiumlab

import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class QuietCanvasRuntimeTest{
    private fun field(name:String)=MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}
    private fun controls(a:MainActivity)=MainActivity::class.java.getDeclaredMethod("updateControls").apply{isAccessible=true}.invoke(a)
    private fun visible(a:MainActivity,name:String)=(field(name).get(a) as View).visibility
    @Test fun quietCanvasActuallyHidesNativeChromeButKeepsContentAndExplicitExit(){
        val qualifiers=RuntimeEnvironment.getQualifiers();val scale=RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setQualifiers("w320dp-h640dp");RuntimeEnvironment.setFontScale(1.5f)
        val c=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=c.get()
            // Synthetic reader state; actual WebView reflow remains a physical-device check.
            field("shelfOpen").setBoolean(a,false);field("quietCanvas").setBoolean(a,true)
            controls(a)
            assertEquals(View.VISIBLE,visible(a,"readingContent"))
            for(name in listOf("header","readingToolbar","locationToolbar","reentryCue","returnButton","searchRail","audioControls"))
                assertEquals(name,View.GONE,visible(a,name))
            val root=field("root").get(a) as LinearLayout
            val button=field("canvasButton").get(a) as Button
            assertEquals(View.VISIBLE,button.visibility);assertEquals("Show controls",button.text)
            val density=a.resources.displayMetrics.density
            val width=Math.round(320*density);val height=Math.round(640*density)
            root.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));root.layout(0,0,width,height)
            assertTrue(button.width>=Math.round(48*density));assertTrue(button.height>=Math.round(48*density));assertTrue(button.bottom<=height)
            button.performClick();shadowOf(Looper.getMainLooper()).idle()
            assertFalse(field("quietCanvas").getBoolean(a));assertFalse(field("shelfOpen").getBoolean(a))
            assertEquals(View.GONE,visible(a,"header"));assertEquals(View.VISIBLE,visible(a,"readingToolbar"));assertEquals(View.GONE,button.visibility)
            field("quietCanvas").setBoolean(a,true);controls(a)
            a.onBackPressedDispatcher.onBackPressed();shadowOf(Looper.getMainLooper()).idle()
            assertFalse(field("quietCanvas").getBoolean(a));assertFalse(field("shelfOpen").getBoolean(a))
            assertEquals(View.VISIBLE,visible(a,"readingContent"))
        }finally{c.pause().stop().destroy();RuntimeEnvironment.setQualifiers(qualifiers);RuntimeEnvironment.setFontScale(scale)}
    }
    @Test fun unresponsiveWebViewCannotTrapControlsAndParentCancellationIsNotSwallowed(){
        kotlinx.coroutines.runBlocking {
            assertEquals("actual",CanvasAnchor.capture("last saved"){"actual"})
            assertEquals("last saved",CanvasAnchor.capture("last saved"){null})
            assertEquals("last saved",CanvasAnchor.capture("last saved"){kotlinx.coroutines.delay(1000);"too late"})
            assertEquals("last saved",CanvasAnchor.capture("last saved"){throw IllegalStateException("unavailable")})
            assertTrue(CanvasAnchor.restore{true})
            assertFalse(CanvasAnchor.restore{throw IllegalStateException("unavailable")})
            assertTrue(runCatching{CanvasAnchor.capture("last saved"){throw kotlinx.coroutines.CancellationException("stale")}}.exceptionOrNull() is kotlinx.coroutines.CancellationException)
        }
    }
    @Test fun audioAndLibraryNeverRemainInHiddenControlsState(){
        val c=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=c.get();field("shelfOpen").setBoolean(a,false);field("quietCanvas").setBoolean(a,true);controls(a)
            field("mode").setInt(a,1);controls(a)
            assertFalse(field("quietCanvas").getBoolean(a));assertEquals(View.VISIBLE,visible(a,"readingToolbar"));assertEquals(View.GONE,visible(a,"audioControls"))
            assertEquals(View.GONE,visible(a,"canvasButton"))
            field("mode").setInt(a,0);field("quietCanvas").setBoolean(a,true);controls(a)
            field("shelfOpen").setBoolean(a,true);controls(a)
            assertFalse(field("quietCanvas").getBoolean(a));assertEquals(View.VISIBLE,visible(a,"libraryPanel"))
            assertEquals(View.GONE,visible(a,"readingContent"))
        }finally{c.pause().stop().destroy()}
    }
    @Test fun actualReadingSurfaceKeepsOneRowAndSameHeightWhenListenStarts(){
        val c=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=c.get();field("shelfOpen").setBoolean(a,false);field("quietCanvas").setBoolean(a,false)
            val root=field("root").get(a) as LinearLayout
            val content=field("readingContent").get(a) as View
            val density=a.resources.displayMetrics.density
            fun layout():Int{
                controls(a);val w=Math.round(411*density);val h=Math.round(840*density)
                root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY));root.layout(0,0,w,h)
                return content.height
            }
            val silentHeight=layout()
            assertTrue("At least 90% of safe height for the book",silentHeight >= (root.height-root.paddingTop-root.paddingBottom)*.90)
            assertEquals(View.VISIBLE,visible(a,"readingToolbar"))
            for(name in listOf("header","locationToolbar","audioControls","searchRail","returnButton","reentryCue","sleepTimerButton","followButton"))
                assertEquals(name,View.GONE,visible(a,name))
            field("mode").setInt(a,1);val status=field("status").get(a) as android.widget.TextView
            status.text="Preparing offline narration…"
            assertEquals("Starting narration cannot repaginate the visible text",silentHeight,layout())
            status.text="Could not locate visible text"
            assertEquals("Error overlay cannot consume reading height",silentHeight,layout())
            field("mode").setInt(a,2)
            assertEquals("Listen-only cannot change the reading frame",silentHeight,layout())
        }finally{c.pause().stop().destroy()}
    }
}
