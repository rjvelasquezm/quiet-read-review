package com.quietpixel.readiumlab

import android.app.Activity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.readium.r2.navigator.preferences.TextAlign

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class AppearanceRuntimeTest{
    @Test fun newSpacingChoicesAreIndependentAndMapToActualReadiumPreferences(){
        val old=ReaderStyle.restore("LITERATA","PAPER",115,true)
        val original=ReaderTypography.preferences(old)
        assertEquals(1.15,original.pageMargins!!,0.001);assertNull(original.lineHeight)
        assertEquals(false,original.scroll);assertEquals(true,original.publisherStyles)
        val margins=old.withMargin(ReaderStyle.Margin.WIDE).withScroll(true)
        val a=ReaderTypography.preferences(margins)
        assertEquals(1.65,a.pageMargins!!,0.001);assertEquals(true,a.scroll);assertEquals(true,a.publisherStyles);assertNull(a.lineHeight)
        val relaxed=margins.withLeading(ReaderStyle.Leading.RELAXED).withParagraph(ReaderStyle.Paragraph.NORMAL).withAlignment(ReaderStyle.Alignment.JUSTIFY).withHyphens(true)
        val b=ReaderTypography.preferences(relaxed)
        assertEquals(1.9,b.lineHeight!!,0.001);assertEquals(0.75,b.paragraphSpacing!!,0.001)
        assertEquals(TextAlign.JUSTIFY,b.textAlign);assertEquals(true,b.hyphens);assertEquals(false,b.publisherStyles)
        assertEquals(1.65,b.pageMargins!!,0.001);assertEquals(true,b.scroll)
        val restored=relaxed.withAuthorLayout(true)
        assertNull(ReaderTypography.preferences(restored).lineHeight)
        assertEquals(ReaderStyle.Leading.RELAXED,restored.leading())
        assertEquals(relaxed,restored.withAuthorLayout(false))
        assertEquals(15,old.withBrightness(1).brightnessPercent())
        assertEquals(100,old.withBrightness(120).brightnessPercent())
        assertEquals(0,old.withBrightness(0).brightnessPercent())
    }
    @Test fun weightingUsesActualReadiumPreferenceAndAcceptsLegacyBookBackup(){
        val old=ReaderStyle.defaults(1f)
        assertNull(ReaderTypography.preferences(old).fontWeight)
        val weighted=old.withWeight(ReaderStyle.Weight.MEDIUM).withPaper(ReaderStyle.Paper.NIGHT)
        assertFalse(weighted.authorLayout());assertEquals(1.25,ReaderTypography.preferences(weighted).fontWeight!!,0.001)
        assertEquals(weighted,BookAppearance.decode(BookAppearance.encode(weighted)))
        val legacy=BookAppearance.encode(weighted).also{it.remove("weight")}
        assertEquals(ReaderStyle.Weight.PUBLISHER,BookAppearance.decode(legacy).weight())
        assertNull(ReaderTypography.preferences(weighted.withAuthorLayout(true)).fontWeight)
        assertEquals(1.25,ReaderTypography.preferences(weighted.withAuthorLayout(true).withAuthorLayout(false)).fontWeight!!,0.001)
        assertNull(ReaderTypography.preferences(weighted.withWeight(ReaderStyle.Weight.PUBLISHER)).fontWeight)
    }
    @Test fun actualAppearanceDialogPersistsScrollMarginSpacingAndWindowOnlyBrightness(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=controller.get()
            val prefs=a.getSharedPreferences("quiet-appearance",Activity.MODE_PRIVATE)
            val method=MainActivity::class.java.getDeclaredMethod("openAppearance").apply{isAccessible=true}
            fun choose(index:Int,choice:Int){
                method.invoke(a)
                val main=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                main.listView.performItemClick(main.listView,index,index.toLong())
                val next=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                next.listView.performItemClick(next.listView,choice,choice.toLong())
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            }
            choose(3,1);assertTrue(prefs.getBoolean("scroll",false))
            choose(4,2);assertEquals("WIDE",prefs.getString("margin",null))
            choose(5,2);assertEquals("RELAXED",prefs.getString("leading",null));assertFalse(prefs.getBoolean("author",true))
            choose(9,2);assertEquals(25,prefs.getInt("brightness",-1));assertEquals(0.25f,a.window.attributes.screenBrightness,0.001f)
            choose(9,0);assertEquals(-1f,a.window.attributes.screenBrightness,0.001f)
            choose(12,3);assertEquals("MEDIUM",prefs.getString("weight",null))
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun nightThemeUsesReadiumsDarkPaletteWithoutStrippingAuthoredLayout(){
        val normal=ReaderStyle.defaults(1f)
        val night=normal.withPaper(ReaderStyle.Paper.NIGHT)
        val p=ReaderTypography.preferences(night)
        assertEquals(org.readium.r2.navigator.preferences.Theme.DARK,p.theme)
        assertEquals(true,p.publisherStyles)
        assertEquals(normal.effectiveScale(),night.effectiveScale(),0.001)
        val c=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=c.get()
            fun field(n:String)=MainActivity::class.java.getDeclaredField(n).apply{isAccessible=true}
            field("style").set(a,night)
            MainActivity::class.java.getDeclaredMethod("applyChrome").apply{isAccessible=true}.invoke(a)
            val root=field("root").get(a) as android.view.View
            val toolbar=field("readingToolbar").get(a) as android.view.View
            val play=field("play").get(a) as android.widget.Button
            assertEquals(ReaderStyle.Paper.NIGHT.back,(root.background as android.graphics.drawable.ColorDrawable).color)
            assertEquals(ReaderStyle.Paper.NIGHT.back,(toolbar.background as android.graphics.drawable.ColorDrawable).color)
            assertEquals(ReaderStyle.Paper.NIGHT.ink,play.currentTextColor)
        }finally{c.pause().stop().destroy()}
    }

}
