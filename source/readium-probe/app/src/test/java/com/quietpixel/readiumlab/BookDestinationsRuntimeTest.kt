package com.quietpixel.readiumlab

import android.app.Activity
import android.content.DialogInterface
import android.net.Uri
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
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
import org.robolectric.shadows.ShadowAlertDialog
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class BookDestinationsRuntimeTest{
    private fun fixture()=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-landmarks.epub")
    private fun views(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))}
    @Test fun realEpubAuthoredLandmarksAndRomanPrintedLabelsMatchVerifiedSource()=runBlocking{
        val context=RuntimeEnvironment.getApplication()
        val imported=FixtureStore.import(context,Uri.fromFile(fixture()))
        val p=FixtureStore.open(context,imported.book.id)
        try{
            assertTrue(BookDestinations.hasAuthored(p))
            val catalog=BookDestinations.read(p)
            assertEquals(listOf("Prólogo","Bibliografía","Invalid index"),catalog.landmarks.map{it.label})
            assertEquals(listOf("xii","17","42"),catalog.pages.map{it.label})
            assertEquals("Bibliografía",BookDestinations.matching(catalog.landmarks,"BIBLIOGRAFIA").single().label)
            assertEquals("17",BookDestinations.matching(catalog.pages,"17").single().label)
            assertNull(BookDestinations.verify(p,catalog.landmarks.last()))
            val exact=BookDestinations.verify(p,catalog.landmarks[1])
            assertNotNull(exact);assertEquals("reveal",ReadingExtent.fragment(exact!!))
            val page=BookDestinations.verify(p,catalog.pages[1])
            assertNotNull(page);assertEquals("return",ReadingExtent.fragment(page!!))
            val positions=BookPositions.read(p)
            assertTrue(positions.entries.isNotEmpty())
            val original=positions.entries.last()
            val preview=LocationPreview(positions,original)
            assertEquals(original,preview.cursor);assertNull(preview.commitTarget())
            assertTrue(preview.select(0));assertEquals(positions.entries.first(),preview.commitTarget())
            assertTrue(preview.select(positions.entries.lastIndex));assertEquals(original,preview.commitTarget())
            assertFalse(preview.select(-1));assertEquals(original,preview.commitTarget())
        }finally{p.close()}
    }
    @Test fun typedExactLocationAndPercentMapToRealEditionPositionsAndRejectInvalidInput()=runBlocking{
        val context=RuntimeEnvironment.getApplication()
        val imported=FixtureStore.import(context,Uri.fromFile(fixture()))
        val p=FixtureStore.open(context,imported.book.id)
        try{
            val pos=BookPositions.read(p);assertTrue(pos.entries.isNotEmpty())
            val original=pos.entries.first();val preview=LocationPreview(pos,original)
            val loc=LocationPreview.InputUnit.LOCATION;val pct=LocationPreview.InputUnit.PERCENT
            assertTrue(preview.selectInput(pos.entries.size.toString(),loc));assertEquals(pos.entries.last(),preview.commitTarget())
            for(invalid in listOf("0","-1","1.2","1e2","", "99999999999999999999",(pos.entries.size+1).toString())){
                assertFalse(invalid,preview.selectInput(invalid,loc));assertNull(preview.commitTarget());assertEquals(original,preview.cursor)
            }
            assertTrue(preview.selectInput("100",pct));assertEquals(pos.entries.last(),preview.commitTarget())
            assertTrue(preview.selectInput("0",pct));assertEquals(pos.entries.first(),preview.commitTarget())
            assertTrue(preview.selectInput("35.25",pct))
            val expected=pos.entries.minByOrNull{kotlin.math.abs(it.locations.totalProgression!!-.3525)}
            assertEquals(expected,preview.commitTarget());assertEquals("Nearest available reading location to 35.25%",preview.numericRequest)
            assertTrue(preview.selectInput("35,25",pct));assertEquals(expected,preview.commitTarget())
            for(invalid in listOf("100.01","1.234","NaN","-1","1e2","", "99999999999999999999")){
                assertFalse(invalid,preview.selectInput(invalid,pct));assertNull(preview.commitTarget());assertNull(preview.numericRequest)
            }
            assertTrue(preview.select(0));assertNull(preview.numericRequest)
            for(i in -100..1100){
                val sample=i/1000.0
                assertEquals(pos.entries.indices.minByOrNull{kotlin.math.abs(pos.entries[it].locations.totalProgression!!-sample)},pos.nearestProgressIndex(sample))
            }
            assertNull(pos.nearestProgressIndex(Double.NaN))
            assertTrue(pos.labelAt(pos.entries.lastIndex).startsWith("Location ${pos.entries.size} of "))
        }finally{p.close()}
    }
    @Test fun nativeLandmarkAndPageFilterNeverNavigatesUntilExplicitSelection()=runBlocking{
        val context=RuntimeEnvironment.getApplication()
        val imported=FixtureStore.import(context,Uri.fromFile(fixture()))
        val p=FixtureStore.open(context,imported.book.id)
        val old=RuntimeEnvironment.getQualifiers();val scale=RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setQualifiers("w320dp-h640dp");RuntimeEnvironment.setFontScale(1.5f)
        val c=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val a=c.get();val selected=mutableListOf<BookDestinations.Entry>()
            val panel=DestinationPanel(a,BookDestinations.read(p),ReaderStyle.Paper.PAPER){selected.add(it)}
            a.setContentView(panel)
            assertEquals(3,panel.list.adapter.count)
            panel.query.setText("prologo");assertEquals(1,panel.list.adapter.count)
            assertTrue(selected.isEmpty())
            panel.pages.performClick();assertEquals("",panel.query.text.toString());assertEquals(3,panel.list.adapter.count)
            panel.query.setText("42")
            val row=panel.list.adapter.getView(0,null,panel.list)
            assertEquals("42",(row as TextView).text.toString())
            panel.list.performItemClick(row,0,panel.list.adapter.getItemId(0))
            assertEquals(listOf("42"),selected.map{it.label});assertEquals(BookDestinations.Kind.PAGE,selected.single().kind)
            panel.busy(true);assertFalse(panel.list.isEnabled);assertFalse(panel.query.isEnabled)
            panel.busy(false);assertTrue(panel.list.isEnabled)
            val d=a.resources.displayMetrics.density;val width=Math.round(320*d);val height=Math.round(640*d)
            panel.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));panel.layout(0,0,width,height)
            assertTrue(panel.pages.width>=Math.round(48*d));assertTrue(panel.landmarks.width>=Math.round(48*d))
        }finally{c.destroy();p.close();RuntimeEnvironment.setQualifiers(old);RuntimeEnvironment.setFontScale(scale)}
    }
    @Test fun actualNativeLocationEndpointButtonsPreviewWithoutAutomaticCommit()=runBlocking{
        val context=RuntimeEnvironment.getApplication()
        val imported=FixtureStore.import(context,Uri.fromFile(fixture()))
        val p=FixtureStore.open(context,imported.book.id)
        val positions=BookPositions.read(p)
        val c=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        fun field(name:String)=MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}
        try{
            val a=c.get()
            field("shelfOpen").setBoolean(a,false);field("publication").set(a,p);field("currentBookId").set(a,imported.book.id);field("positions").set(a,positions)
            MainActivity::class.java.getDeclaredMethod("openLocation").apply{isAccessible=true}.invoke(a)
            val dialog=ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(dialog.isShowing)
            assertFalse(dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled)
            val root=dialog.window!!.decorView
            val beginning=views(root).filterIsInstance<Button>().first{it.text=="Beginning"}
            val last=views(root).filterIsInstance<Button>().first{it.text=="Last location"}
            beginning.performClick();assertTrue(dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled)
            assertTrue(views(root).filterIsInstance<TextView>().any{it.text.toString().contains("Location 1 of ")})
            last.performClick();assertTrue(views(root).filterIsInstance<TextView>().any{it.text.toString().contains("Location ${positions.entries.size} of ")})
            val input=views(root).filterIsInstance<android.widget.EditText>().first{it.contentDescription=="Exact jump value"}
            val unit=views(root).filterIsInstance<android.widget.Spinner>().first{it.contentDescription=="Jump unit"}
            input.setText("0");assertFalse(dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled)
            assertNotNull(input.error)
            input.setText("1");assertTrue(dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled)
            assertNull(input.error)
            unit.setSelection(1)
            shadowOf(android.os.Looper.getMainLooper()).idle()
            input.setText("35.25");assertTrue(dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled)
            assertTrue(views(root).filterIsInstance<TextView>().any{it.text.toString().contains("Nearest available reading location to 35.25%")})
            input.setText("101");assertFalse(dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled)
            input.setText("");assertFalse(dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled)
            last.performClick();assertTrue(dialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled);assertEquals("",input.text.toString())
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
            shadowOf(android.os.Looper.getMainLooper()).idle()
            assertFalse(dialog.isShowing)
        }finally{field("publication").set(c.get(),null);c.pause().stop().destroy();p.close()}
    }
}
