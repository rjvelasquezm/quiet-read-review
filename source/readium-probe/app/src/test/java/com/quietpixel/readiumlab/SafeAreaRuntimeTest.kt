package com.quietpixel.readiumlab

import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class SafeAreaRuntimeTest{
    private fun field(name:String)=MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}
    private fun view(a:MainActivity,name:String)=field(name).get(a) as View
    private fun update(a:MainActivity)=MainActivity::class.java.getDeclaredMethod("updateControls").apply{isAccessible=true}.invoke(a)
    private fun layout(root:View,w:Int,h:Int){
        root.measure(View.MeasureSpec.makeMeasureSpec(w,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(h,View.MeasureSpec.EXACTLY))
        root.layout(0,0,w,h)
    }
    private fun insets(root:View,l:Int,t:Int,r:Int,b:Int,ime:Int=0){
        val supplied=WindowInsetsCompat.Builder()
            .setInsets(WindowInsetsCompat.Type.systemBars(),Insets.of(0,t,0,b))
            .setInsets(WindowInsetsCompat.Type.displayCutout(),Insets.of(l,t,r,0))
            .setInsets(WindowInsetsCompat.Type.ime(),Insets.of(0,0,0,ime))
            .build()
        ViewCompat.dispatchApplyWindowInsets(root,supplied)
    }
    @Test fun android17PortraitInsetsAreAppliedOnceAndQuietCanvasStaysOutsideSystemBars(){
        val previous=RuntimeEnvironment.getQualifiers();val scale=RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-port");RuntimeEnvironment.setFontScale(1.5f)
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=controller.get();val root=view(a,"root") as LinearLayout
            field("shelfOpen").setBoolean(a,false);update(a)
            val d=a.resources.displayMetrics.density;fun dp(n:Int)=Math.round(n*d)
            val w=dp(320);val h=dp(640)
            insets(root,dp(6),dp(32),dp(8),dp(24))
            insets(root,dp(6),dp(32),dp(8),dp(24))
            assertEquals(dp(6),root.paddingLeft);assertEquals(dp(32),root.paddingTop);assertEquals(dp(8),root.paddingRight);assertEquals(dp(24),root.paddingBottom)
            layout(root,w,h)
            assertEquals(View.GONE,view(a,"header").visibility)
            val toolbar=view(a,"readingToolbar")
            assertEquals(dp(48),toolbar.height)
            assertTrue(toolbar.bottom<=h-dp(24))
            val content=view(a,"readingContent")
            assertTrue(content.left>=dp(6));assertTrue(content.right<=w-dp(8));assertTrue(content.top>=dp(32))
            assertTrue(content.height>=((h-dp(32)-dp(24))*.90).toInt())
            field("quietCanvas").setBoolean(a,true);update(a);layout(root,w,h)
            assertEquals(View.VISIBLE,view(a,"canvasButton").visibility);assertTrue(view(a,"canvasButton").bottom<=h-dp(24))
            assertTrue(view(a,"readingContent").top>=dp(32))
            // IME and system nav bar are unioned, never double-padded.
            insets(root,dp(6),dp(32),dp(8),dp(24),dp(240))
            assertEquals(dp(240),root.paddingBottom)
        }finally{controller.pause().stop().destroy();RuntimeEnvironment.setQualifiers(previous);RuntimeEnvironment.setFontScale(scale)}
    }
    @Test fun android17LandscapeShortHeightRetainsContentAndAudioTransportWithinInsets(){
        val previous=RuntimeEnvironment.getQualifiers();val scale=RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setQualifiers("w640dp-h320dp-land");RuntimeEnvironment.setFontScale(1.5f)
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=controller.get();val root=view(a,"root") as LinearLayout
            field("shelfOpen").setBoolean(a,false);field("mode").setInt(a,1);field("follow").setBoolean(a,false)
            (view(a,"status") as TextView).text="An intentionally long diagnostic that is accessible in full even with compact landscape controls. ".repeat(4)
            update(a)
            val d=a.resources.displayMetrics.density;fun dp(n:Int)=Math.round(n*d)
            val w=dp(640);val h=dp(320)
            insets(root,dp(42),dp(24),dp(10),dp(24));layout(root,w,h)
            // The 0.64 reader-first spec retired the permanent top/audio bars.
            // Verify safe-area behavior through the one actual transport row,
            // not visibility of obsolete detached bars.
            assertEquals(View.GONE,view(a,"header").visibility);assertEquals(View.VISIBLE,view(a,"readingToolbar").visibility)
            assertEquals(View.GONE,view(a,"audioControls").visibility)
            for(name in listOf("locationToolbar","followButton","returnButton","searchRail","reentryCue","sleepTimerButton")){
                assertEquals(name,View.GONE,view(a,name).visibility)
            }
            val content=view(a,"readingContent")
            assertTrue("Reader keeps most of safe height even during audio and error",content.height>=((h-2*dp(24))*.80).toInt())
            assertTrue(content.left>=dp(42));assertTrue(content.right<=w-dp(10));assertTrue(content.top>=dp(24))
            val toolbar=view(a,"readingToolbar")
            assertEquals(dp(48),toolbar.height)
            assertTrue(toolbar.bottom<=h-dp(24))
            val status=view(a,"status") as TextView
            assertEquals(2,status.maxLines);assertTrue(status.isClickable);assertTrue(status.contentDescription.length>100)
            // Hidden short-height navigation still has an explicit menu route.
            MainActivity::class.java.getDeclaredMethod("openMenu").apply{isAccessible=true}.invoke(a)
            val menu=org.robolectric.shadows.ShadowPopupMenu.getLatestPopupMenu()
            val labels=(0 until menu.menu.size()).map{menu.menu.getItem(it).title.toString()}
            assertTrue(labels.containsAll(listOf("Go to location","Find in book","Toggle bookmark","Follow audio","Sleep timer")))
            menu.dismiss()
            status.performClick()
            val full=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(full.isShowing)
            assertEquals(status.text.toString(),org.robolectric.Shadows.shadowOf(full).message.toString())
            full.dismiss()
        }finally{controller.pause().stop().destroy();RuntimeEnvironment.setQualifiers(previous);RuntimeEnvironment.setFontScale(scale)}
    }
}
