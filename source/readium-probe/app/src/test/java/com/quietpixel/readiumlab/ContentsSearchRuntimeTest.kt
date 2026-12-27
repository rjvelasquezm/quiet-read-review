package com.quietpixel.readiumlab

import android.app.Activity
import android.view.View
import android.widget.Button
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
class ContentsSearchRuntimeTest{
    @Test fun actualNativeFilterRetainsOriginalChapterIndexCurrentAndNoAutomaticNavigation(){
        val qualifiers=RuntimeEnvironment.getQualifiers();val scale=RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setQualifiers("w320dp-h640dp");RuntimeEnvironment.setFontScale(1.5f)
        val c=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val a=c.get();val selected=mutableListOf<Int>();var back=0
            val panel=ContentsPanel(a,{back++},{selected.add(it)})
            a.setContentView(panel)
            val rows=listOf(ContentsPanel.Row("Prólogo",0),ContentsPanel.Row("El corazón",1),ContentsPanel.Row("Capital and risk",0),ContentsPanel.Row("Capital allocation",2))
            panel.show("A very long title for the book",rows,2,true)
            assertEquals(4,panel.chapterList.adapter.count)
            panel.searchField.setText("capital")
            assertEquals(2,panel.chapterList.adapter.count);assertEquals(2L,panel.chapterList.adapter.getItemId(0))
            assertEquals("Capital and risk, current chapter",panel.chapterList.adapter.getView(0,null,panel.chapterList).contentDescription)
            assertTrue(selected.isEmpty())
            val row=panel.chapterList.adapter.getView(1,null,panel.chapterList)
            panel.chapterList.performItemClick(row,1,panel.chapterList.adapter.getItemId(1))
            assertEquals(listOf(3),selected)
            panel.searchField.setText("EL CORAZON")
            assertEquals(1,panel.chapterList.adapter.count);assertEquals(1L,panel.chapterList.adapter.getItemId(0))
            panel.searchField.setText("not a real chapter")
            assertEquals(0,panel.chapterList.adapter.count);assertEquals(listOf(3),selected)
            panel.clearSearch.performClick();assertEquals(4,panel.chapterList.adapter.count)
            panel.searchField.setText("prologo")
            panel.show("Other book",listOf(ContentsPanel.Row("Only new section",0)),0,false)
            assertEquals("",panel.searchField.text.toString());assertEquals(1,panel.chapterList.adapter.count)
            assertEquals(View.GONE,panel.clearSearch.visibility)
            val density=a.resources.displayMetrics.density;val width=Math.round(320*density);val height=Math.round(640*density)
            panel.searchField.setText("new")
            panel.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));panel.layout(0,0,width,height)
            assertTrue(panel.searchField.width>=Math.round(48*density));assertTrue(panel.clearSearch.width>=Math.round(48*density));assertTrue(panel.clearSearch.height>=Math.round(48*density)-1)
            panel.backButton.performClick();assertEquals(1,back);assertEquals(listOf(3),selected)
        }finally{c.destroy();RuntimeEnvironment.setQualifiers(qualifiers);RuntimeEnvironment.setFontScale(scale)}
    }
}
