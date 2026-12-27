package com.quietpixel.readiumlab

import android.app.Activity
import android.net.Uri
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class NotebookSearchRuntimeTest{
    @Test fun realLocalMarksCanBeFilteredByPassageOrNoteWithoutChangingTheirIdsOrExportScope()=runBlocking{
        val context=RuntimeEnvironment.getApplication()
        val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-landmarks.epub")
        val imported=FixtureStore.import(context,Uri.fromFile(fixture))
        val p=FixtureStore.open(context,imported.book.id)
        val old=RuntimeEnvironment.getQualifiers();val scale=RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setQualifiers("w320dp-h640dp");RuntimeEnvironment.setFontScale(1.5f)
        val c=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val first=BookSearch.find(p,"Uncertainty and ignorance").hits.single().locator
            val second=BookSearch.find(p,"broken clock").hits.single().locator
            val a=Annotations.add(context,imported.book.id,p,first,"Una reflexión económica")
            val b=Annotations.add(context,imported.book.id,p,second)
            val actual=Annotations.list(context,imported.book.id)
            val calls=mutableListOf<String>()
            val panel=AnnotationPanel(c.get(),{calls.add("back")},{calls.add("export-all")},{calls.add("open:$it")},{calls.add("edit:$it")},{calls.add("remove:$it")})
            c.get().setContentView(panel);panel.show(actual)
            val d=c.get().resources.displayMetrics.density;val width=Math.round(320*d);val height=Math.round(640*d)
            fun layout(){panel.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));panel.layout(0,0,width,height);shadowOf(android.os.Looper.getMainLooper()).idle()}
            layout();assertEquals(2,panel.list.adapter.count)
            panel.query.setText("REFLEXION ignorance")
            assertEquals(1,panel.list.adapter.count)
            assertEquals(a.id,(panel.list.adapter.getItem(0) as Annotations.Mark).id)
            val row=panel.list.adapter.getView(0,null,panel.list) as LinearLayout
            val actions=row.getChildAt(row.childCount-1) as LinearLayout
            for(i in 0..2)(actions.getChildAt(i) as Button).performClick()
            assertEquals(listOf("open:${a.id}","edit:${a.id}","remove:${a.id}"),calls)
            panel.query.setText("nothing")
            assertEquals(0,panel.list.adapter.count)
            assertTrue(panel.exportButton.isEnabled)
            assertEquals("Export all",panel.exportButton.text.toString());panel.exportButton.performClick()
            assertEquals("export-all",calls.last())
            panel.clearQuery.performClick();assertEquals(2,panel.list.adapter.count)
            panel.filterPicker.setSelection(1);layout()
            assertEquals(1,panel.list.adapter.count);assertEquals(a.id,(panel.list.adapter.getItem(0) as Annotations.Mark).id)
            panel.filterPicker.setSelection(2);layout()
            assertEquals(1,panel.list.adapter.count);assertEquals(b.id,(panel.list.adapter.getItem(0) as Annotations.Mark).id)
            panel.query.setText("clock");layout()
            assertTrue(panel.clearQuery.width>=Math.round(48*d));assertTrue(panel.clearQuery.height>=Math.round(48*d)-1)
            panel.resetFilters();layout();assertEquals(2,panel.list.adapter.count)
            assertEquals(actual,Annotations.list(context,imported.book.id))
        }finally{c.destroy();p.close();RuntimeEnvironment.setQualifiers(old);RuntimeEnvironment.setFontScale(scale)}
    }
}
