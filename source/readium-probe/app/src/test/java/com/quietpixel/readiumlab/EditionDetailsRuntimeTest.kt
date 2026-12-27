package com.quietpixel.readiumlab

import android.app.Activity
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import kotlinx.coroutines.runBlocking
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
class EditionDetailsRuntimeTest{
    private fun views(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))}
    @Test fun actualAuthorLanguageIdentifierFileSizeAndNativeDetailsWithoutSelecting()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val original=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-shelf-cover.epub")
        val book=FixtureStore.import(app,Uri.fromFile(original)).book
        val active=FixtureStore.state.value.bookId
        val info=FixtureStore.editionDetails(app,book.id)
        assertEquals("The Green Notebook",info.title)
        assertEquals("Lucía Álvarez",info.authors)
        assertEquals(listOf("en"),info.languages)
        assertEquals("urn:quiet-read:controlled-pilot:A",info.identifier)
        assertEquals(2,info.sections)
        assertEquals(original.length(),info.sizeBytes)
        assertTrue(info.importedAt>0)
        assertEquals(active,FixtureStore.state.value.bookId)
        assertFalse(EditionDetails.message(app,info).contains(book.file.absolutePath))
        assertTrue(EditionDetails.message(app,info).contains("Reading sections: 2"))
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            val prior=FixtureStore.state.value.bookId
            val method=MainActivity::class.java.getDeclaredMethod("showEditionDetails",String::class.java).apply{isAccessible=true}
            method.invoke(activity,book.id)
            val until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(15)
            var dialog:android.app.AlertDialog?=null
            while(System.nanoTime()<until){
                shadowOf(Looper.getMainLooper()).idle()
                val latest=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                if(latest!=null&&shadowOf(latest).title=="The Green Notebook"&&latest.isShowing){dialog=latest;break}
                Thread.sleep(30)
            }
            assertNotNull(dialog)
            val details=requireNotNull(dialog)
            val text=shadowOf(details).message.toString()
            assertTrue(text.contains("Lucía Álvarez"));assertTrue(text.contains("urn:quiet-read:controlled-pilot:A"))
            assertTrue(text.contains("Edition ID: "+book.id.take(12)))
            assertEquals(prior,FixtureStore.state.value.bookId)
            details.getButton(android.app.AlertDialog.BUTTON_NEUTRAL).performClick()
            shadowOf(Looper.getMainLooper()).idle()
            val clip=activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            assertEquals(book.id,clip.primaryClip?.getItemAt(0)?.text?.toString())
            assertEquals(prior,FixtureStore.state.value.bookId)
            assertArrayEquals(original.readBytes(),book.file.readBytes())
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun importedSortUsesLocalTimestampKeepsMissingAndSampleLastAndBacksUpPreference(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get()
            val panel=LibraryPanel(activity,{},{},{},{})
            activity.setContentView(panel)
            val entries=listOf(
                LibraryPanel.Entry("a","Alpha",importedAt=100),
                LibraryPanel.Entry("b","Beta",importedAt=300),
                LibraryPanel.Entry("c","Charlie",importedAt=0),
                LibraryPanel.Entry("s","Sample",sample=true,importedAt=500))
            panel.books(entries,null)
            panel.sortButton.performClick()
            val dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            val idx=(0 until dialog.listView.adapter.count).first{dialog.listView.adapter.getItem(it).toString()=="Imported"}
            dialog.listView.performItemClick(dialog.listView,idx,idx.toLong())
            shadowOf(Looper.getMainLooper()).idle()
            val ids=views(panel).filterIsInstance<Button>().mapNotNull{it.tag as? String}.filter{it in listOf("a","b","c","s")}.toList()
            assertEquals(listOf("b","a","c","s"),ids)
            assertEquals("IMPORTED",BackupSettings.capture(activity).getString("shelf-sort"))
            val recreated=LibraryPanel(activity,{},{},{},{})
            recreated.books(entries,null);assertEquals("Sort · Imported",recreated.sortButton.text)
        }finally{controller.pause().stop().destroy()}
    }
}
