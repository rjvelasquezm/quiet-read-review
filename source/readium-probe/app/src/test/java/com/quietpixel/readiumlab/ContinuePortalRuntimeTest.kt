package com.quietpixel.readiumlab

import android.content.Intent
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.Shadows.shadowOf
import org.xmlpull.v1.XmlPullParser

/** Local framework test; never requests an actual launcher pin. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ContinuePortalRuntimeTest {
    @Test fun neutralIntentAndWidgetContainNoBookMetadata(){
        val ctx=RuntimeEnvironment.getApplication()
        val intent=ContinueReadingPortal.intent(ctx)
        assertEquals(MainActivity::class.java.name,intent.component!!.className)
        assertEquals(ContinueReadingPortal.ACTION,intent.action)
        assertNull(intent.data);assertNull(intent.extras)
        assertEquals(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP,intent.flags)
        val shortcut=ContinueReadingPortal.shortcut(ctx)
        assertEquals("Continue reading",shortcut.shortLabel.toString())
        assertNull(shortcut.intent!!.extras)
        assertNull(shortcut.intent!!.data)
        val pending=ContinueReadingPortal.widgetTap(ctx)
        assertTrue(pending.isImmutable)
        assertEquals(ContinueReadingPortal.ACTION,shadowOf(pending).savedIntent.action)
        assertNull(shadowOf(pending).savedIntent.extras)
        val view=ContinueReadingPortal.views(ctx).apply(ctx,FrameLayout(ctx))
        // The static RemoteViews layout contains literal neutral label, not a dynamic book title.
        fun texts(v:View):List<String>{
            if(v is TextView)return listOf(v.text.toString())
            if(v is android.view.ViewGroup)return (0 until v.childCount).flatMap{texts(v.getChildAt(it))}
            return emptyList()
        }
        assertEquals(listOf("Continue reading"),texts(view))
        val parser=ctx.resources.getXml(com.quietpixel.readiumlab.R.xml.quiet_continue_widget_info)
        while(parser.eventType!=XmlPullParser.START_TAG)parser.next()
        val ns="http://schemas.android.com/apk/res/android"
        assertEquals(0,parser.getAttributeIntValue(ns,"updatePeriodMillis",-1))
        assertEquals(1,parser.getAttributeIntValue(ns,"widgetCategory",-1))
        parser.close()
    }
}
