package com.quietpixel.readiumlab

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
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
class BookAppearanceRuntimeTest{
    private val a="d".repeat(64)
    private val b="e".repeat(64)
    @Test fun explicitEditionOverridesAreIndependentAndRestorePreservesExistingValue(){
        val app=RuntimeEnvironment.getApplication()
        val global=ReaderStyle.defaults(1f).withPaper(ReaderStyle.Paper.PAPER).withSize(115)
        BookAppearance.saveGlobal(app,global)
        assertEquals(global,BookAppearance.effective(app,a).style)
        assertNull(BookAppearance.effective(app,a).overrideId)
        val one=global.withPaper(ReaderStyle.Paper.NIGHT).withSize(145).withMargin(ReaderStyle.Margin.WIDE)
        BookAppearance.saveOverride(app,a,one)
        assertEquals(one,BookAppearance.effective(app,a).style)
        assertEquals(a,BookAppearance.effective(app,a).overrideId)
        assertEquals(global,BookAppearance.effective(app,b).style)
        val changed=global.withSize(160)
        BookAppearance.saveGlobal(app,changed)
        assertEquals(one,BookAppearance.effective(app,a).style)
        assertEquals(changed,BookAppearance.effective(app,b).style)
        assertFalse(BookAppearance.restoreIfAbsent(app,a,changed))
        assertEquals(one,BookAppearance.getOverride(app,a))
        assertTrue(BookAppearance.restoreIfAbsent(app,b,one))
        assertEquals(one,BookAppearance.getOverride(app,b))
        BookAppearance.clearOverride(app,a)
        assertNull(BookAppearance.getOverride(app,a))
        assertEquals(changed,BookAppearance.effective(app,a).style)
        assertEquals(one,BookAppearance.effective(app,b).style)
        assertEquals(one,BookAppearance.decode(JSONObject(BookAppearance.encode(one).toString())))
        assertTrue(runCatching{BookAppearance.decode(BookAppearance.encode(one).put("face","unknown"))}.isFailure)
        assertTrue(runCatching{BookAppearance.decode(BookAppearance.encode(one).put("size",999))}.isFailure)
        assertTrue(runCatching{BookAppearance.decode(BookAppearance.encode(one).put("author","true"))}.isFailure)
        assertTrue(runCatching{BookAppearance.decode(BookAppearance.encode(one).put("foreign","ignored"))}.isFailure)
        assertTrue(runCatching{BookAppearance.saveOverride(app,"../outside",one)}.isFailure)
        BookAppearance.clearOverride(app,b)
    }
    @Test fun actualScopeDialogChangesOnlyThisEditionAndCanReturnToDefaults()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-pilot-a.epub")
        val distinct=File(app.cacheDir,"book-appearance-native.epub")
        java.util.zip.ZipFile(fixture).use{z->java.util.zip.ZipOutputStream(distinct.outputStream()).use{out->
            out.setComment("Distinct synthetic book appearance test")
            for(e in z.entries().toList()){
                val entry=java.util.zip.ZipEntry(e.name)
                if(e.name=="mimetype"){entry.method=java.util.zip.ZipEntry.STORED;entry.size=e.size;entry.compressedSize=e.size;entry.crc=e.crc}
                out.putNextEntry(entry);z.getInputStream(e).use{it.copyTo(out)};out.closeEntry()
            }
        }}
        val book=FixtureStore.import(app,Uri.fromFile(distinct)).book
        val pub=FixtureStore.open(app,book.id)
        val global=ReaderStyle.defaults(app.resources.configuration.fontScale).withPaper(ReaderStyle.Paper.PAPER).withSize(115)
        BookAppearance.saveGlobal(app,global)
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            fun field(name:String,value:Any?){MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}.set(activity,value)}
            field("currentBookId",book.id);field("publication",pub);field("shelfOpen",false);field("style",global)
            val method=MainActivity::class.java.getDeclaredMethod("openAppearance").apply{isAccessible=true}
            fun choose(index:Int,choice:Int){
                method.invoke(activity)
                val main=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                main.listView.performItemClick(main.listView,index,index.toLong())
                val dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                dialog.listView.performItemClick(dialog.listView,choice,choice.toLong())
                shadowOf(android.os.Looper.getMainLooper()).idle()
            }
            choose(12,1)
            assertEquals(global,BookAppearance.getOverride(app,book.id))
            choose(1,4)
            assertEquals(145,BookAppearance.getOverride(app,book.id)?.sizePercent())
            assertEquals(global,BookAppearance.global(app))
            choose(2,2)
            assertEquals(ReaderStyle.Paper.NIGHT,BookAppearance.getOverride(app,book.id)?.paper())
            assertEquals(ReaderStyle.Paper.PAPER,BookAppearance.global(app).paper())
            choose(12,0)
            assertNull(BookAppearance.getOverride(app,book.id))
            assertEquals(global,MainActivity::class.java.getDeclaredField("style").apply{isAccessible=true}.get(activity))
            assertEquals(global,BookAppearance.global(app))
        }finally{controller.pause().stop().destroy()}
    }
}
