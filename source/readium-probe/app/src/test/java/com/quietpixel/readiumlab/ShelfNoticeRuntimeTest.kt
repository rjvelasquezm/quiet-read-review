package com.quietpixel.readiumlab

import android.app.Activity
import android.content.Context
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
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
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ShelfNoticeRuntimeTest{
    private fun views(v:View):Sequence<View> = sequence{
        yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))
    }
    private fun text(panel:LibraryPanel,value:String)=views(panel).filterIsInstance<TextView>().any{it.text.toString()==value}
    private fun button(panel:LibraryPanel,value:String)=views(panel).filterIsInstance<Button>().single{it.text.toString()==value}
    private fun idle(ms:Long=25)=shadowOf(Looper.getMainLooper()).idleFor(ms,TimeUnit.MILLISECONDS)
    private fun waitFor(message:String,condition:()->Boolean){
        val until=System.nanoTime()+TimeUnit.SECONDS.toNanos(30)
        while(System.nanoTime()<until){idle();if(condition())return;Thread.sleep(20)}
        fail(message)
    }
    private fun field(a:MainActivity,name:String)=MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}.get(a)
    private fun gate(name:String)=FixtureStore::class.java.getDeclaredField(name).apply{isAccessible=true}.get(FixtureStore) as Mutex

    @Test fun nativeNoticeOwnsMessageAndRetryIndependentlyOfRowUpdatesAndImportReport(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val a=controller.get();var retries=0
            val selected=mutableListOf<String>()
            val panel=LibraryPanel(a,{selected+=it},{},{},{retries++})
            a.setContentView(panel)
            panel.books(listOf(LibraryPanel.Entry("exact","A local title")),null)
            val row=views(panel).filterIsInstance<Button>().single{it.tag=="exact"}
            panel.notice("Loading your books…");val old=panel.noticeTicket()
            panel.notice("Book could not open. Existing records preserved.",true)
            val retry=button(panel,"Refresh library")
            assertEquals(View.VISIBLE,retry.visibility)
            assertFalse(panel.noticeIfCurrent(old,"Choose a book or import another EPUB."))
            assertFalse(panel.noticeIfCurrent(old,"Could not load the library.",true))
            panel.books(listOf(LibraryPanel.Entry("exact","A local title",author="Author")),null)
            assertSame(row,views(panel).filterIsInstance<Button>().single{it.tag=="exact"})
            assertTrue(row.text.toString().contains("Author"))
            assertTrue(text(panel,"Book could not open. Existing records preserved."))
            assertEquals(View.VISIBLE,retry.visibility)
            assertTrue(retry.performClick());assertEquals(1,retries)
            row.performClick();assertEquals(listOf("exact"),selected)
            // Even identical text is a distinct later user action.
            val error=panel.noticeTicket()
            panel.notice("Book could not open. Existing records preserved.",true)
            assertFalse(panel.noticeIfCurrent(error,"Stale success"))
            // A fresh explicit refresh may publish one completion.
            panel.notice("Loading your books…");val fresh=panel.noticeTicket()
            assertTrue(panel.noticeIfCurrent(fresh,"Choose a book or import another EPUB."))
            assertFalse(panel.noticeIfCurrent(fresh,"Stale failure",true))
            assertEquals(View.GONE,retry.visibility)
            panel.notice("Loading your books…");val importBefore=panel.noticeTicket()
            val report=ImportReport(listOf(ImportReport.Item("file.epub","Book",ImportReport.Status.ADDED,null)))
            panel.importReport(report)
            assertFalse(panel.noticeIfCurrent(importBefore,"Stale library message",true))
            assertTrue(text(panel,report.summary()))
            assertEquals(View.VISIBLE,panel.reportButton.visibility)
            assertTrue(panel.reportButton.isEnabled)
            assertEquals(View.GONE,retry.visibility)
        }finally{controller.pause().stop().destroy()}
    }

    @Test fun realActivityLateDiscoveryDoesNotEraseNewOpeningAndFreshRetryCompletes()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val file=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-shelf-cover.epub")
        val book=FixtureStore.import(app,Uri.fromFile(file)).book
        app.getSharedPreferences("quiet-library",Context.MODE_PRIVATE).edit().putBoolean("shelf-open",true).commit()
        val old=FixtureStore.state.value
        val init=gate("initializing");val records=gate("recordMutex");val owner=Any()
        init.lock(owner);records.lock(owner)
        val controller=Robolectric.buildActivity(MainActivity::class.java)
        var started=false
        try{
            val activity=controller.create().start().resume().visible().get();started=true
            val panel=views(activity.window.decorView).filterIsInstance<LibraryPanel>().single()
            waitFor("Actual library discovery must wait at the store gate"){(field(activity,"shelfJob") as Job?)?.isActive==true}
            assertTrue(text(panel,"Loading your books…"))
            val row=views(panel).filterIsInstance<Button>().single{it.tag==book.id}
            row.performClick()
            waitFor("Actual book request must be active"){(field(activity,"bookJob") as Job?)?.isActive==true}
            assertTrue(text(panel,"Opening book…"))
            val openingTicket=panel.noticeTicket()
            init.unlock(owner)
            // Discovery can enumerate local copies; only the book's record and
            // shelf metadata remain blocked. The old notice cannot win the race.
            waitFor("Actual discovery returns while the requested book is still blocked"){
                (field(activity,"shelfJob") as Job?)?.isActive!=true&&(field(activity,"bookJob") as Job?)?.isActive==true
            }
            assertEquals(openingTicket,panel.noticeTicket())
            assertTrue(text(panel,"Opening book…"))
            assertEquals(old,FixtureStore.state.value)
            assertSame(row,views(panel).filterIsInstance<Button>().single{it.tag==book.id})
            // A new explicit refresh supersedes the reveal and starts a new notice.
            MainActivity::class.java.getDeclaredMethod("openLibrary",Boolean::class.javaPrimitiveType).apply{isAccessible=true}.invoke(activity,true)
            records.unlock(owner)
            waitFor("Fresh discovery should finish and provide real guidance"){
                (field(activity,"shelfJob") as Job?)?.isActive!=true&&(field(activity,"bookJob") as Job?)?.isActive!=true&&
                text(panel,"Choose a book or import another EPUB.")
            }
            assertEquals(old.bookId,FixtureStore.state.value.bookId)
            assertNull(field(activity,"visual"))
            assertTrue(panel.importButton.isEnabled)
        }finally{
            if(init.holdsLock(owner))init.unlock(owner)
            if(records.holdsLock(owner))records.unlock(owner)
            if(started)controller.pause().stop()
            controller.destroy()
        }
    }
}
