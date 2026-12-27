package com.quietpixel.readiumlab

import android.app.Activity
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.DialogInterface
import android.os.Looper
import android.view.ViewGroup
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.view.View
import android.widget.CheckBox
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowContentResolver
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class NotebookExportRuntimeTest{
    private fun fixture(name:String)=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/$name")
    private class LocalProvider(private val file:File):ContentProvider(){
        override fun onCreate()=true
        override fun getType(uri:Uri)="text/plain"
        override fun query(uri:Uri,projection:Array<out String>?,selection:String?,selectionArgs:Array<out String>?,sortOrder:String?):Cursor?=null
        override fun insert(uri:Uri,values:ContentValues?):Uri?=null
        override fun delete(uri:Uri,selection:String?,selectionArgs:Array<out String>?)=0
        override fun update(uri:Uri,values:ContentValues?,selection:String?,selectionArgs:Array<out String>?)=0
        override fun openFile(uri:Uri,mode:String):ParcelFileDescriptor=ParcelFileDescriptor.open(file,ParcelFileDescriptor.parseMode(mode))
    }
    @Test fun actualSelectedEditionNotesExportAndContentUriVerificationExcludeHiddenUnlessExplicit()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val a=FixtureStore.import(app,Uri.fromFile(fixture("quiet-nested-toc.epub"))).book
        val b=FixtureStore.import(app,Uri.fromFile(fixture("quiet-landmarks.epub"))).book
        val c=FixtureStore.import(app,Uri.fromFile(fixture("quiet-pilot-a.epub"))).book
        val first=FixtureStore.open(app,a.id)
        val second=FixtureStore.open(app,b.id)
        try{
            Annotations.add(app,a.id,first,BookSearch.find(first,"broken clock").hits.single().locator,"Visible notebook thought")
            Annotations.add(app,b.id,second,BookSearch.find(second,"Uncertainty and ignorance").hits.single().locator,"Hidden notebook secret")
            ShelfVisibility.set(app,b.id,true)
            val selection=NotebookExport.Selection(NotebookExport.editions(app))
            assertFalse(selection.choose(b.id,true));assertTrue(selection.choose(a.id,true));assertTrue(selection.choose(c.id,true))
            val saved=NotebookExport.prepare(app,selection.snapshot())
            assertEquals(2,saved.selectedBooks);assertEquals(1,saved.booksWithMarks);assertEquals(1,saved.marks);assertEquals(1,saved.notes)
            val text=saved.bytes.toString(Charsets.UTF_8)
            assertTrue(text.contains("Visible notebook thought"));assertFalse(text.contains("Hidden notebook secret"))
            selection.showHidden(true);assertTrue(selection.choose(b.id,true))
            val both=NotebookExport.prepare(app,selection.snapshot())
            assertEquals(2,both.booksWithMarks);assertEquals(2,both.marks)
            assertTrue(both.bytes.toString(Charsets.UTF_8).contains("Hidden notebook secret"))
            assertTrue(both.bytes.toString(Charsets.UTF_8).contains(a.id.take(12)))
            selection.showHidden(false)
            assertFalse(selection.selected(b.id))
            val output=File(app.cacheDir,"notebook-export-test.txt")
            val provider=LocalProvider(output)
            provider.attachInfo(app,ProviderInfo().apply{authority="quiet.read.notes.test";exported=false})
            ShadowContentResolver.registerProviderInternal("quiet.read.notes.test",provider)
            val uri=Uri.parse("content://quiet.read.notes.test/selected")
            assertTrue(NotebookExport.write(app,uri,saved))
            assertArrayEquals(saved.bytes,output.readBytes())
            assertTrue(runCatching{NotebookExport.write(app,Uri.fromFile(output),saved)}.isFailure)
            // Selected hidden state changing after selection invalidates the preview.
            val original=selection.snapshot()
            ShelfVisibility.set(app,a.id,true)
            assertTrue(runCatching{NotebookExport.prepare(app,original)}.isFailure)
            ShelfVisibility.set(app,a.id,false)
            // A corrupt selected notebook must not silently produce an incomplete export.
            val record=File(app.noBackupFilesDir,"annotations/${a.id}.json")
            record.writeText("corrupted test record")
            assertTrue(runCatching{NotebookExport.prepare(app,selection.snapshot())}.isFailure)
            assertEquals("Hidden notebook secret",Annotations.list(app,b.id).single().note)
            assertArrayEquals(fixture("quiet-nested-toc.epub").readBytes(),a.file.readBytes())
        }finally{first.close();second.close()}
    }
    private fun views(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))}
    @Test fun actualLibraryNotesButtonReviewsSelectedContentAndLaunchesDocumentPicker()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val book=FixtureStore.import(app,Uri.fromFile(fixture("quiet-landmarks.epub"))).book
        val pub=FixtureStore.open(app,book.id)
        try{Annotations.add(app,book.id,pub,BookSearch.find(pub,"broken clock").hits.single().locator,"Explicit export from library")}finally{pub.close()}
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=controller.get()
            val library=views(a.window.decorView).filterIsInstance<LibraryPanel>().single()
            library.notesButton.performClick()
            val selectionDialog=ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(selectionDialog.isShowing);assertFalse(selectionDialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled)
            val panel=views(selectionDialog.window!!.decorView).filterIsInstance<NotebookExportPanel>().single()
            val chosen=(0 until panel.list.adapter.count).first{(panel.list.adapter.getItem(it) as NotebookExport.Edition).id==book.id}
            (panel.list.adapter.getView(chosen,null,panel.list) as CheckBox).performClick()
            assertTrue(selectionDialog.getButton(DialogInterface.BUTTON_POSITIVE).isEnabled)
            assertNull(shadowOf(a).nextStartedActivityForResult)
            selectionDialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            val until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20)
            var review:android.app.AlertDialog?=null
            while(System.nanoTime()<until){
                shadowOf(Looper.getMainLooper()).idle()
                val dlg=ShadowAlertDialog.getLatestAlertDialog()
                if(dlg!==selectionDialog&&dlg.isShowing){review=dlg;break}
                Thread.sleep(25)
            }
            assertNotNull(review);assertTrue(shadowOf(review!!).message.toString().contains("1 highlight"))
            assertNull(shadowOf(a).nextStartedActivityForResult)
            review.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val picker=shadowOf(a).nextStartedActivityForResult
            assertNotNull(picker);assertEquals(Intent.ACTION_CREATE_DOCUMENT,picker.intent.action);assertEquals("text/plain",picker.intent.type)
            val file=File(app.cacheDir,"library-notes-flow.txt")
            val provider=LocalProvider(file)
            provider.attachInfo(app,ProviderInfo().apply{authority="quiet.read.notes.flow";exported=false})
            ShadowContentResolver.registerProviderInternal("quiet.read.notes.flow",provider)
            val uri=Uri.parse("content://quiet.read.notes.flow/output")
            shadowOf(a).receiveResult(picker.intent,Activity.RESULT_OK,Intent().setData(uri))
            val done=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20)
            while(System.nanoTime()<done){
                shadowOf(Looper.getMainLooper()).idle()
                if(file.isFile&&library.notesButton.isEnabled)break
                Thread.sleep(25)
            }
            assertTrue(file.isFile);assertTrue(file.readText().contains("Explicit export from library"));assertTrue(library.notesButton.isEnabled)
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun nativeSelectionNoDefaultHiddenBulkExcludedAndExplicitIndividualChoice(){
        val old=RuntimeEnvironment.getQualifiers();val scale=RuntimeEnvironment.getFontScale()
        RuntimeEnvironment.setQualifiers("w320dp-h640dp-port");RuntimeEnvironment.setFontScale(1.5f)
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val app=controller.get()
            val rows=listOf(NotebookExport.Edition("a","One visible",false),NotebookExport.Edition("b","Hidden notebook",true),NotebookExport.Edition("c","Other visible",false))
            val selection=NotebookExport.Selection(rows)
            val panel=NotebookExportPanel(app,selection,ReaderStyle.Paper.PAPER)
            app.setContentView(panel)
            assertEquals(0,panel.selection().size);assertEquals(2,panel.list.adapter.count)
            panel.includeHidden.isChecked=true
            assertEquals(3,panel.list.adapter.count)
            panel.selectShown.performClick()
            assertEquals(listOf("a","c"),panel.selection().map{it.id})
            panel.query.setText("hidden")
            assertEquals(1,panel.list.adapter.count)
            val check=panel.list.adapter.getView(0,null,panel.list) as CheckBox
            assertFalse(check.isChecked);check.performClick()
            assertEquals(listOf("a","b","c"),panel.selection().map{it.id})
            panel.includeHidden.isChecked=false
            assertEquals(listOf("a","c"),panel.selection().map{it.id})
            panel.clear.performClick();assertTrue(panel.selection().isEmpty())
            val d=app.resources.displayMetrics.density
            panel.measure(View.MeasureSpec.makeMeasureSpec(Math.round(320*d),View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(Math.round(640*d),View.MeasureSpec.EXACTLY))
            panel.layout(0,0,panel.measuredWidth,panel.measuredHeight)
            assertTrue(panel.selectShown.width>=Math.round(48*d));assertTrue(panel.clear.width>=Math.round(48*d))
            var imports=0;var notes=0
            val library=LibraryPanel(app,{},{imports++},{},{},notebook={notes++})
            app.setContentView(library)
            val width=Math.round(320*d);val height=Math.round(640*d)
            library.measure(View.MeasureSpec.makeMeasureSpec(width,View.MeasureSpec.EXACTLY),View.MeasureSpec.makeMeasureSpec(height,View.MeasureSpec.EXACTLY));library.layout(0,0,width,height)
            for(button in listOf(library.importButton,library.notesButton)){
                val bounds=android.graphics.Rect(0,0,button.width,button.height)
                library.offsetDescendantRectToMyCoords(button,bounds)
                assertTrue(bounds.left>=library.paddingLeft&&bounds.right<=width-library.paddingRight)
                assertTrue(button.width>=Math.round(48*d)&&button.height>=Math.round(48*d))
            }
            library.importButton.performClick();library.notesButton.performClick()
            assertEquals(1,imports);assertEquals(1,notes)
            library.busy(true);assertFalse(library.notesButton.isEnabled)
            val many=NotebookExport.Selection((1..65).map{NotebookExport.Edition(it.toString(),"Test $it",false)})
            assertFalse(many.chooseShown(""));assertEquals(0,many.count)
        }finally{controller.destroy();RuntimeEnvironment.setQualifiers(old);RuntimeEnvironment.setFontScale(scale)}
    }
}
