package com.quietpixel.readiumlab

import android.app.Activity
import android.content.ClipData
import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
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
class ImportReportRuntimeTest{
    private fun views(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))}
    @Test fun actualPickerImportsMixedBatchWithoutObscuringShelfAndProvidesNamedOutcomes(){
        val app=RuntimeEnvironment.getApplication()
        val original=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-nested-toc.epub")
        val fixture=File(app.cacheDir,"mixed-import-epub.epub")
        java.util.zip.ZipFile(original).use{z->java.util.zip.ZipOutputStream(fixture.outputStream()).use{out->
            out.setComment("Distinct original synthetic mixed import test")
            for(e in z.entries().toList()){
                val entry=java.util.zip.ZipEntry(e.name)
                if(e.name=="mimetype"){entry.method=java.util.zip.ZipEntry.STORED;entry.size=e.size;entry.compressedSize=e.size;entry.crc=e.crc}
                out.putNextEntry(entry);z.getInputStream(e).use{it.copyTo(out)};out.closeEntry()
            }
        }}
        val bytes=fixture.readBytes();val id=EpubArchive.hash(fixture.toPath())
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            val panel=views(activity.window.decorView).filterIsInstance<LibraryPanel>().single()
            val firstDialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            assertTrue(panel.importButton.performClick())
            shadowOf(Looper.getMainLooper()).idle()
            val started=shadowOf(activity).nextStartedActivityForResult
            assertEquals(Intent.ACTION_OPEN_DOCUMENT,started.intent.action)
            val uris=(1..4).map{Uri.parse("content://quiet.synthetic/mixed/$it")}
            val resolver=shadowOf(activity.contentResolver)
            resolver.registerInputStreamSupplier(uris[0]){java.io.ByteArrayInputStream(bytes)}
            resolver.registerInputStreamSupplier(uris[1]){java.io.ByteArrayInputStream(bytes)}
            resolver.registerInputStreamSupplier(uris[2]){java.io.ByteArrayInputStream("broken zip".toByteArray())}
            resolver.registerInputStreamSupplier(uris[3]){java.io.ByteArrayInputStream("%PDF-1.7\nnot an ebook".toByteArray())}
            val clip=ClipData.newRawUri("first",uris[0]).apply{for(i in 1..3)addItem(ClipData.Item(uris[i]))}
            shadowOf(activity).receiveResult(started.intent,Activity.RESULT_OK,Intent().setData(uris[0]).apply{clipData=clip})
            val until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30)
            while(System.nanoTime()<until){
                shadowOf(Looper.getMainLooper()).idle()
                if(panel.reportButton.isShown&&panel.importButton.isEnabled)break
                Thread.sleep(40)
            }
            assertTrue(panel.reportButton.isShown);assertTrue(panel.importButton.isEnabled)
            val text=views(panel).filterIsInstance<TextView>().map{it.text.toString()}.toList()
            assertTrue(text.any{it=="1 added · 1 already in library · 2 not imported"})
            assertTrue(views(panel).filterIsInstance<Button>().any{it.tag==id})
            assertTrue("Mixed results must not force another dialog",org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()===firstDialog)
            val committed=FixtureStore.shelf.value.single{it.id==id}
            assertArrayEquals(bytes,committed.file.readBytes())
            assertArrayEquals(bytes,fixture.readBytes())
            assertTrue(panel.reportButton.performClick())
            val dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            val message=shadowOf(dialog).message.toString()
            assertTrue(message.contains("1. Added:"));assertTrue(message.contains("2. Already in library:"))
            assertTrue(message.contains("3. Not imported:"));assertTrue(message.contains("4. Not imported:"))
            assertTrue(message.contains("not a readable EPUB archive"));assertTrue(message.contains("PDF is not supported yet"))
            assertEquals("Import details (4)",panel.reportButton.text.toString())
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(panel.importButton.isEnabled);assertTrue(panel.reportButton.isShown)
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun diagnosticsKeepHiddenDuplicateGuidanceAndPlainLabels(){
        val report=ImportReport(listOf(
            ImportReport.Item("my\nfile.epub","A book",ImportReport.Status.DUPLICATE,"This edition is hidden. Restore it from Hidden books."),
            ImportReport.Item("bad.epub",null,ImportReport.Status.FAILED,"Protected EPUB cannot open. Choose an unprotected EPUB; no DRM is removed.")))
        assertEquals("0 added · 1 already in library · 1 not imported",report.summary())
        assertTrue(report.details().contains("File: my file.epub"))
        assertTrue(report.details().contains("Restore it from Hidden books"))
        assertTrue(report.details().contains("no DRM is removed"))
    }
}
