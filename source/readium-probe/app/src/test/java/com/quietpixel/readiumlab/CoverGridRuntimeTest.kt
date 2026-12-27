package com.quietpixel.readiumlab

import android.app.Activity
import android.content.Context
import android.graphics.Bitmap
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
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
class CoverGridRuntimeTest{
    private fun views(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))}
    @Test fun nativeGridUsesAuthoredCoverStableClickableCardsAndFiltersOnNarrowLargeText(){
        val qualifiers=RuntimeEnvironment.getQualifiers();val scale=RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setQualifiers("w320dp-h640dp")
        RuntimeEnvironment.setFontScale(1.5f)
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get()
            activity.getSharedPreferences("quiet-library",Context.MODE_PRIVATE).edit().putString("shelf-layout","LIST").commit()
            val chosen=mutableListOf<String>();val managed=mutableListOf<String>();val hidden=mutableListOf<String>()
            val panel=LibraryPanel(activity,{chosen.add(it)},{},{},{},{entry,_->hidden.add(entry.id)},{},{managed.add(it.id)})
            activity.setContentView(panel)
            val cover=Bitmap.createBitmap(80,120,Bitmap.Config.ARGB_8888)
            val list=listOf(LibraryPanel.Entry("alpha","A very long authored title for a reader",author="Author",cover=cover,organization=ShelfOrganization.State(true)),
                LibraryPanel.Entry("beta","Second book"),LibraryPanel.Entry("gamma","Third book",author="Another"))
            panel.books(list,null)
            fun card(id:String)=views(panel).filterIsInstance<Button>().single{it.tag==id}
            assertNotNull(card("alpha").compoundDrawablesRelative[0])
            assertEquals("Switch to cover grid",panel.layoutButton.contentDescription)
            panel.layoutButton.performClick()
            assertEquals("Switch to list",panel.layoutButton.contentDescription)
            assertEquals("GRID",BackupSettings.capture(activity).getString("shelf-layout"))
            val density=activity.resources.displayMetrics.density
            val width=Math.round(320*density);val height=Math.round(640*density)
            panel.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY))
            panel.layout(0,0,width,height)
            val first=card("alpha");val second=card("beta");val third=card("gamma")
            assertNotNull(first.compoundDrawablesRelative[1])
            assertNotNull("A coverless book has a neutral tile, not an invented cover",second.compoundDrawablesRelative[1])
            assertNull(first.compoundDrawablesRelative[0])
            val one=first.parent as LinearLayout;val two=second.parent as LinearLayout
            assertSame(one.parent,two.parent);assertNotSame(one.parent,(third.parent as LinearLayout).parent)
            assertTrue(one.right<=two.left);assertTrue(one.width>=Math.round(96*density));assertTrue(two.right<=(one.parent as View).width)
            for(button in views(one).filterIsInstance<Button>()){
                assertTrue(button.width>=Math.round(48*density)-1);assertTrue(button.height>=Math.round(48*density)-1)
            }
            first.performClick();assertEquals(listOf("alpha"),chosen)
            views(one).filterIsInstance<Button>().single{it.contentDescription=="Organize "+list[0].title}.performClick()
            assertEquals(listOf("alpha"),managed)
            views(one).filterIsInstance<Button>().single{it.contentDescription=="Hide "+list[0].title}.performClick()
            assertEquals(listOf("alpha"),hidden)
            panel.books(list.map{if(it.id=="alpha")it.copy(percent=42)else it},null)
            assertSame(first,card("alpha"));assertTrue(card("alpha").contentDescription.toString().contains("42%"))
            // A filtered grid reuses/detaches existing cards without leaving a parent or a stale action.
            panel.searchField.setText("Second");assertEquals("beta",card("beta").tag)
            assertTrue(views(panel).filterIsInstance<Button>().none{it.tag=="alpha"})
            panel.searchField.setText("");assertEquals(3,list.count{card(it.id).isShown})
            val recreated=LibraryPanel(activity,{},{},{},{})
            recreated.books(list,null)
            assertEquals("Switch to list",recreated.layoutButton.contentDescription)
            panel.layoutButton.performClick()
            assertEquals("LIST",BackupSettings.capture(activity).getString("shelf-layout"))
            assertNotNull(card("alpha").compoundDrawablesRelative[0])
            assertNull(card("alpha").compoundDrawablesRelative[1])
        }finally{
            controller.get().getSharedPreferences("quiet-library",Context.MODE_PRIVATE).edit().putString("shelf-layout","LIST").commit()
            controller.pause().stop().destroy();RuntimeEnvironment.setQualifiers(qualifiers);RuntimeEnvironment.setFontScale(scale)
        }
    }
}
