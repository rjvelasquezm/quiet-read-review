package com.quietpixel.readiumlab

import android.content.Context
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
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
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ShelfForegroundRuntimeTest{
    private fun views(v:View):Sequence<View> = sequence{
        yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))
    }
    private fun idle(ms:Long=25)=shadowOf(Looper.getMainLooper()).idleFor(ms,TimeUnit.MILLISECONDS)
    private fun until(message:String,condition:()->Boolean){
        val end=System.nanoTime()+TimeUnit.SECONDS.toNanos(30)
        while(System.nanoTime()<end){
            idle()
            if(condition())return
            Thread.sleep(20)
        }
        fail(message)
    }
    private fun field(a:MainActivity,name:String)=MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}.get(a)
    private fun queue(name:String)=FixtureStore::class.java.getDeclaredField(name).apply{isAccessible=true}.get(FixtureStore) as Mutex
    private fun loaded(a:MainActivity)=(field(a,"shelfLoaded") as Set<*>).toSet()
    @Test fun stopRetiresBlockedMetadataButUserImportFinishesAndForegroundResumesExactly()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        FixtureStore.ensure(app)
        app.getSharedPreferences("quiet-library",Context.MODE_PRIVATE).edit().putBoolean("shelf-open",true).commit()
        val original=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-shelf-cover.epub")
        val clone=File(app.cacheDir,"foreground-import.epub")
        ZipFile(original).use{zip->ZipOutputStream(clone.outputStream()).use{out->
            out.setComment("Foreground cancellation and user import test")
            for(e in zip.entries().toList()){
                val entry=ZipEntry(e.name)
                if(e.name=="mimetype"){entry.method=ZipEntry.STORED;entry.size=e.size;entry.compressedSize=e.size;entry.crc=e.crc}
                out.putNextEntry(entry);zip.getInputStream(e).use{it.copyTo(out)};out.closeEntry()
            }
        }}
        val exact=EpubArchive.hash(clone.toPath())
        val old=FixtureStore.state.value
        val recordGate=queue("recordMutex")
        val importGate=queue("importing")
        val recordOwner=Any();val importOwner=Any()
        recordGate.lock(recordOwner);importGate.lock(importOwner)
        val controller=Robolectric.buildActivity(MainActivity::class.java)
        var started=false
        try{
            val activity=controller.create().start().resume().visible().get();started=true
            until("Display metadata worker should be suspended by the actual store lock"){(field(activity,"shelfDetailsJob") as Job?)?.isActive==true}
            val retired=field(activity,"shelfDetailsJob") as Job
            val loadedBefore=loaded(activity)
            assertTrue(loadedBefore.isEmpty()) // no store read completed
            MainActivity::class.java.getDeclaredMethod("importBooks",List::class.java).apply{isAccessible=true}.invoke(activity,listOf(Uri.fromFile(clone)))
            until("Explicit import must be independently queued"){(field(activity,"importingJob") as Job?)?.isActive==true}
            val userImport=field(activity,"importingJob") as Job
            controller.pause().stop();started=false
            idle(200)
            assertNull(field(activity,"shelfDetailsJob"))
            assertTrue(retired.isCancelled)
            assertTrue(userImport.isActive)
            recordGate.unlock(recordOwner);importGate.unlock(importOwner)
            until("User import must finish while display work is retired"){!userImport.isActive&&FixtureStore.shelf.value.any{it.id==exact}}
            assertFalse(userImport.isCancelled)
            assertEquals(loadedBefore,loaded(activity))
            assertNull(field(activity,"shelfDetailsJob"))
            assertNull(field(activity,"shelfCoverRepairJob"))
            assertEquals(old.bookId,FixtureStore.state.value.bookId)
            assertEquals(old.locator,FixtureStore.state.value.locator)
            assertEquals(old.marks,FixtureStore.state.value.marks)
            val imported=FixtureStore.shelf.value.single{it.id==exact}
            assertArrayEquals(clone.readBytes(),imported.file.readBytes())
            controller.restart().start().resume().visible();started=true
            until("Foreground start must resume retained unfinished metadata"){
                exact in loaded(activity)&&(field(activity,"shelfDetailsJob") as Job?)?.isActive!=true
            }
            val panel=views(activity.window.decorView).filterIsInstance<LibraryPanel>().single()
            panel.searchField.setText("lucia alvarez");idle()
            val row=views(panel).filterIsInstance<Button>().single{it.tag==exact}
            assertTrue(row.text.toString().contains("Lucía Álvarez"))
            assertNotNull(row.compoundDrawablesRelative[0])
            assertEquals(old.bookId,FixtureStore.state.value.bookId)
        }finally{
            if(recordGate.holdsLock(recordOwner))recordGate.unlock(recordOwner)
            if(importGate.holdsLock(importOwner))importGate.unlock(importOwner)
            if(started)controller.pause().stop()
            controller.destroy()
        }
    }
}
