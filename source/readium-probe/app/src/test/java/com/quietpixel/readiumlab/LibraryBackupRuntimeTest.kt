package com.quietpixel.readiumlab

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class LibraryBackupRuntimeTest{
    private fun edition(app:Context,label:String):File{
        val original=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-nested-toc.epub")
        val target=File(app.cacheDir,"$label.epub")
        ZipFile(original).use{source->
            ZipOutputStream(target.outputStream()).use{out->
                out.setComment("Quiet Read backup runtime test $label")
                for(e in source.entries().toList()){
                    val entry=ZipEntry(e.name)
                    if(e.name=="mimetype"){entry.method=ZipEntry.STORED;entry.size=e.size;entry.compressedSize=e.size;entry.crc=e.crc}
                    out.putNextEntry(entry);source.getInputStream(e).use{it.copyTo(out)};out.closeEntry()
                }
            }
        }
        return target
    }
    private fun digest(bytes:ByteArray)=JSONObject().put("size",bytes.size).put("sha256",
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)})
    private fun pack(app:Context,book:File,id:String,progress:ByteArray,notes:ByteArray,unsafe:Boolean=false,tampered:Boolean=false,appearance:JSONObject?=null,organization:JSONObject?=null):File{
        val raw=book.readBytes()
        val entry=JSONObject().put("id",id).put("book",digest(raw)).put("progress",digest(progress)).put("annotations",digest(notes))
            .put("hidden",true).put("recent",123L)
        appearance?.let{entry.put("appearance",it)}
        organization?.let{entry.put("organization",it)}
        val manifest=JSONObject().put("version",1).put("editions",JSONArray().put(entry)).put("settings",JSONObject().put("speed",110))
        val result=File(app.cacheDir,"backup-"+UUID.randomUUID()+".zip")
        ZipOutputStream(result.outputStream()).use{out->
            fun add(name:String,data:ByteArray){out.putNextEntry(ZipEntry(name));out.write(data);out.closeEntry()}
            add("books/$id.epub",raw);add("progress/$id.qrp",progress)
            add("annotations/$id.json",if(tampered)notes.clone().also{it[0]=(it[0].toInt() xor 1).toByte()}else notes)
            add("manifest.json",manifest.toString().toByteArray())
            if(unsafe)add("../escape",byteArrayOf(1))
        }
        return result
    }
    @Test fun freshEditionPreviewRestoreAndRepeatPreserveNewerChanges()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        FixtureStore.ensure(app)
        val file=edition(app,"fresh-backup")
        val id=EpubArchive.hash(file.toPath())
        val publication=FixtureStore.inspectBackupBook(app,file,id)
        val first=BookSearch.find(publication,"Uncertainty and ignorance").hits.single().locator
        val second=BookSearch.find(publication,"broken clock").hits.single().locator
        val mark=Annotations.add(app,id,publication,first,"Backup thought")
        val annotations=Annotations.portable(app,id)
        Annotations.remove(app,id,mark.id)
        publication.close()
        val bookmark=FixtureJournal.Mark(UUID.randomUUID().toString(),first,"Backed-up bookmark")
        val progress=ProgressAdapter.export(id,FixtureStore.State(id,first,listOf(bookmark),true,true))
        val importedAppearance=ReaderStyle.defaults(1f).withPaper(ReaderStyle.Paper.NIGHT).withSize(145).withMargin(ReaderStyle.Margin.WIDE)
        val importedOrganization=ShelfOrganization.State(true,ShelfOrganization.Status.READING,listOf("History","Travel"))
        val zip=pack(app,file,id,progress,annotations,appearance=BookAppearance.encode(importedAppearance),organization=ShelfOrganization.encode(importedOrganization))
        val originalSelection=FixtureStore.state.value.bookId
        assertFalse(FixtureStore.shelf.value.any{it.id==id})
        LibraryBackup.preview(app,Uri.fromFile(zip)).use{preview->
            assertEquals(1,preview.newBooks);assertEquals(1,preview.bookmarks);assertEquals(1,preview.notes)
            assertFalse(FixtureStore.shelf.value.any{it.id==id})
        }
        val pre=LibraryBackup.preview(app,Uri.fromFile(zip))
        val restored=LibraryBackup.restore(app,pre,true)
        assertEquals(emptyList<String>(),restored.errors);assertEquals(1,restored.added)
        assertEquals(1,restored.bookmarks);assertEquals(1,restored.notes);assertTrue(restored.settingsApplied)
        assertEquals(originalSelection,FixtureStore.state.value.bookId)
        assertEquals(first,FixtureStore.backupSnapshot(app,id).locator)
        assertEquals(listOf(bookmark),FixtureStore.backupSnapshot(app,id).marks)
        assertEquals("Backup thought",Annotations.list(app,id).single().note)
        assertTrue(id in ShelfVisibility.hidden(app))
        assertEquals(110,NarrationSettings.load(app).speedHundredths)
        assertEquals(importedAppearance,BookAppearance.getOverride(app,id))
        assertEquals(importedOrganization,ShelfOrganization.get(app,id))
        val localOrganization=importedOrganization.copy(favorite=false,status=ShelfOrganization.Status.FINISHED)
        ShelfOrganization.save(app,id,localOrganization)
        val localAppearance=importedAppearance.withPaper(ReaderStyle.Paper.WHITE)
        BookAppearance.saveOverride(app,id,localAppearance)
        FixtureStore.position(id,second)
        Annotations.edit(app,id,mark.id,"Newer thought")
        ShelfVisibility.set(app,id,false)
        val repeated=LibraryBackup.restore(app,LibraryBackup.preview(app,Uri.fromFile(zip)),true)
        assertEquals(localAppearance,BookAppearance.getOverride(app,id))
        assertEquals(localOrganization,ShelfOrganization.get(app,id))
        assertEquals(emptyList<String>(),repeated.errors);assertEquals(1,repeated.duplicates)
        assertEquals(0,repeated.bookmarks);assertEquals(0,repeated.notes)
        assertEquals(second,FixtureStore.backupSnapshot(app,id).locator)
        assertEquals("Newer thought",Annotations.list(app,id).single().note)
        assertFalse(id in ShelfVisibility.hidden(app))
        assertArrayEquals(file.readBytes(),FixtureStore.shelf.value.single{it.id==id}.file.readBytes())
    }
    @Test fun exportedLibraryPreviewAndUnsafeArchivesRejected()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val file=edition(app,"export-existing")
        val added=FixtureStore.import(app,Uri.fromFile(file)).book
        val pub=FixtureStore.open(app,added.id)
        val locator=BookSearch.find(pub,"broken clock").hits.single().locator
        val mark=Annotations.add(app,added.id,pub,locator,"Portable note")
        pub.close()
        FixtureStore.position(added.id,locator)
        val data=FixtureStore.backupSnapshot(app,added.id)
        val notes=Annotations.portable(app,added.id)
        val progress=ProgressAdapter.export(added.id,data)
        val override=ReaderStyle.defaults(1f).withFace(ReaderStyle.Face.ATKINSON).withScroll(true)
        BookAppearance.saveOverride(app,added.id,override)
        val organization=ShelfOrganization.State(true,ShelfOrganization.Status.TO_READ,listOf("Fiction"))
        ShelfOrganization.save(app,added.id,organization)
        val export=LibraryBackup.export(app)
        try{
            LibraryBackup.preview(app,Uri.fromFile(export)).use{preview->
                assertEquals(0,preview.newBooks);assertTrue(preview.existingBooks>=2);assertTrue(preview.notes>=1)
                assertEquals(override,preview.editions.single{it.id==added.id}.appearance)
                assertEquals(organization,preview.editions.single{it.id==added.id}.organization)
            }
            val invalid=pack(app,file,added.id,progress,notes,appearance=BookAppearance.encode(override).put("size",99999))
            assertTrue(runCatching{LibraryBackup.preview(app,Uri.fromFile(invalid))}.isFailure)
            assertEquals(override,BookAppearance.getOverride(app,added.id))
            val invalidOrganization=pack(app,file,added.id,progress,notes,organization=ShelfOrganization.encode(organization).put("foreign",true))
            assertTrue(runCatching{LibraryBackup.preview(app,Uri.fromFile(invalidOrganization))}.isFailure)
            assertEquals(organization,ShelfOrganization.get(app,added.id))
            val unsafe=pack(app,file,added.id,progress,notes,unsafe=true)
            val tampered=pack(app,file,added.id,progress,notes,tampered=true)
            assertTrue(runCatching{LibraryBackup.preview(app,Uri.fromFile(unsafe))}.isFailure)
            assertTrue(runCatching{LibraryBackup.preview(app,Uri.fromFile(tampered))}.isFailure)
            assertEquals(mark,Annotations.list(app,added.id).single())
        }finally{export.parentFile?.deleteRecursively()}
    }
    @Test fun exportedSettingsAreExplicitAndBackendNeverRestored() {
        val app=RuntimeEnvironment.getApplication()
        val prefs=app.getSharedPreferences("quiet-narration",Context.MODE_PRIVATE)
        prefs.edit().putString("backend","DEVICE_OFFLINE").commit()
        val valid=JSONObject().put("speed",130).put("face","GARAMOND").put("shelf-sort","AUTHOR")
        BackupSettings.apply(app,valid)
        assertEquals("DEVICE_OFFLINE",prefs.getString("backend",null))
        assertEquals(130,prefs.getInt("speed",0))
        assertFalse(BackupSettings.capture(app).has("backend"))
        assertTrue(runCatching{BackupSettings.validate(JSONObject().put("backend","BUNDLED"))}.isFailure)
        assertTrue(runCatching{BackupSettings.validate(JSONObject().put("size",10000))}.isFailure)
    }
    @Test fun nativeBackupPickerExportAndRestorePreviewCancel(){
        val controller=org.robolectric.Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            fun views(v:android.view.View):Sequence<android.view.View> = sequence{
                yield(v);if(v is android.view.ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))
            }
            fun waitFor(check:()->Boolean){
                val until=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(30)
                while(System.nanoTime()<until){
                    org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
                    if(check())return
                    Thread.sleep(40)
                }
                assertTrue("Expected transition did not finish",check())
            }
            val panel=views(activity.window.decorView).filterIsInstance<LibraryPanel>().single()
            val backup=views(panel).filterIsInstance<android.widget.Button>().single{it.text=="Backup"}
            waitFor{FixtureStore.state.value.ready}
            backup.performClick()
            val menu=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            assertEquals("Library backup",menu.getTitleForTest())
            menu.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            val shadow=org.robolectric.Shadows.shadowOf(activity)
            var picker:org.robolectric.shadows.ShadowActivity.IntentForResult?=null
            waitFor{picker=shadow.nextStartedActivityForResult;picker!=null}
            assertEquals(android.content.Intent.ACTION_CREATE_DOCUMENT,picker!!.intent.action)
            val out=java.io.ByteArrayOutputStream()
            val uri=Uri.parse("content://quiet.synthetic/backup")
            val resolver=org.robolectric.Shadows.shadowOf(activity.contentResolver)
            resolver.registerOutputStream(uri,out)
            resolver.registerInputStreamSupplier(uri){java.io.ByteArrayInputStream(out.toByteArray())}
            shadow.receiveResult(picker!!.intent,android.app.Activity.RESULT_OK,android.content.Intent().setData(uri))
            waitFor{panel.importButton.isEnabled}
            assertTrue(out.size()>500)
            val saved=out.toByteArray()
            val prior=FixtureStore.shelf.value.map{it.id}
            backup.performClick()
            org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().getButton(android.app.AlertDialog.BUTTON_NEUTRAL).performClick()
            picker=null
            waitFor{picker=shadow.nextStartedActivityForResult;picker!=null}
            assertEquals(android.content.Intent.ACTION_OPEN_DOCUMENT,picker!!.intent.action)
            shadow.receiveResult(picker!!.intent,android.app.Activity.RESULT_OK,android.content.Intent().setData(uri))
            waitFor{org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()?.getTitleForTest()=="Restore preview"}
            org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog().getButton(android.app.AlertDialog.BUTTON_NEGATIVE).performClick()
            waitFor{panel.importButton.isEnabled}
            assertEquals(prior,FixtureStore.shelf.value.map{it.id})
            assertArrayEquals(saved,out.toByteArray())
        }finally{controller.pause().stop().destroy()}
    }
    private fun android.app.AlertDialog.getTitleForTest():String?=
        org.robolectric.Shadows.shadowOf(this).title?.toString()

}
