package com.quietpixel.readiumlab

import android.app.Activity
import android.net.Uri
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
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
class ShelfOrganizationRuntimeTest{
    private val a="f".repeat(64);private val b="0".repeat(64)
    private fun views(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))}
    @Test fun explicitStatesAreEditionScopedAndCollectionsDeduplicateWithoutGuessing(){
        val context=RuntimeEnvironment.getApplication()
        val original=ShelfOrganization.State(true,ShelfOrganization.Status.READING,listOf("History","Finanzas"))
        ShelfOrganization.save(context,a,original)
        assertEquals(ShelfOrganization.State(),ShelfOrganization.get(context,b))
        assertEquals(listOf("Finanzas","History"),ShelfOrganization.get(context,a).collections)
        val state=ShelfOrganization.withCollection(ShelfOrganization.get(context,b),"  history  ",ShelfOrganization.names(listOf(original)))
        assertEquals(listOf("History"),state.collections)
        ShelfOrganization.save(context,b,state)
        assertFalse(ShelfOrganization.restoreIfAbsent(context,a,state))
        assertTrue(ShelfOrganization.get(context,a).favorite)
        assertEquals(state,ShelfOrganization.get(context,b))
        assertEquals(state,ShelfOrganization.decode(JSONObject(ShelfOrganization.encode(state).toString())))
        assertTrue(runCatching{ShelfOrganization.decode(ShelfOrganization.encode(state).put("favorite","yes"))}.isFailure)
        assertTrue(runCatching{ShelfOrganization.validate(state.copy(collections=listOf("History","history")))}.isFailure)
        assertTrue(runCatching{ShelfOrganization.withCollection(state,"bad\nname",emptyList())}.isFailure)
        assertTrue(runCatching{ShelfOrganization.validate(state.copy(collections=(1..9).map{"Set $it"}))}.isFailure)
        ShelfOrganization.save(context,a,ShelfOrganization.State())
        assertEquals(ShelfOrganization.State(),ShelfOrganization.get(context,a))
        assertEquals(state,ShelfOrganization.get(context,b))
    }
    @Test fun nativeShelfFiltersFavoritesStatusAndCollectionsAndImportResetsFilter(){
        val controller=Robolectric.buildActivity(Activity::class.java).setup()
        try{
            val activity=controller.get()
            val chosen=mutableListOf<String>()
            val managed=mutableListOf<String>()
            val panel=LibraryPanel(activity,{chosen.add(it)},{},{},{},{_,_->},{},{managed.add(it.id)})
            activity.setContentView(panel)
            val rows=listOf(
                LibraryPanel.Entry(a,"One",organization=ShelfOrganization.State(true,ShelfOrganization.Status.READING,listOf("History"))),
                LibraryPanel.Entry(b,"Two",organization=ShelfOrganization.State(false,ShelfOrganization.Status.FINISHED,listOf("Fiction"))),
                LibraryPanel.Entry("hidden","Hidden",hidden=true,organization=ShelfOrganization.State(true,ShelfOrganization.Status.READING,listOf("History"))))
            panel.books(rows,a)
            fun ids()=views(panel).filterIsInstance<Button>().mapNotNull{it.tag as? String}.filter{it in listOf(a,b,"hidden")}.toList()
            assertEquals(setOf(a,b),ids().toSet())
            val manage=views(panel).filterIsInstance<Button>().single{it.contentDescription=="Organize One"}
            manage.performClick();assertEquals(listOf(a),managed)
            fun filter(label:String){
                panel.filterButton.performClick()
                val dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                val i=(0 until dialog.listView.adapter.count).first{dialog.listView.adapter.getItem(it).toString()==label}
                dialog.listView.performItemClick(dialog.listView,i,i.toLong())
                shadowOf(Looper.getMainLooper()).idle()
            }
            filter("Favorites");assertEquals(listOf(a),ids())
            filter("Finished");assertEquals(listOf(b),ids())
            filter("History");assertEquals(listOf(a),ids())
            panel.searchField.setText("no-match");assertTrue(ids().isEmpty())
            panel.importReport(ImportReport(listOf(ImportReport.Item("book.epub","Book",ImportReport.Status.ADDED,null))))
            assertEquals(setOf(a,b),ids().toSet());assertEquals("",panel.searchField.text.toString())
            panel.hiddenButton.performClick();assertEquals(listOf("hidden"),ids())
            assertFalse(panel.filterButton.isEnabled)
            panel.hiddenButton.performClick();assertEquals(setOf(a,b),ids().toSet())
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun actualOrganizationDialogFavoriteAndCollectionKeepEditionUnchanged()=runBlocking{
        val context=RuntimeEnvironment.getApplication()
        val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-pilot-a.epub")
        val distinct=File(context.cacheDir,"organization-dialog.epub")
        java.util.zip.ZipFile(fixture).use{z->java.util.zip.ZipOutputStream(distinct.outputStream()).use{out->
            out.setComment("Distinct original synthetic organization test")
            for(e in z.entries().toList()){
                val entry=java.util.zip.ZipEntry(e.name)
                if(e.name=="mimetype"){entry.method=java.util.zip.ZipEntry.STORED;entry.size=e.size;entry.compressedSize=e.size;entry.crc=e.crc}
                out.putNextEntry(entry);z.getInputStream(e).use{it.copyTo(out)};out.closeEntry()
            }
        }}
        val book=FixtureStore.import(context,Uri.fromFile(distinct)).book
        val before=book.file.readBytes()
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            val entry=LibraryPanel.Entry(book.id,book.title)
            val method=MainActivity::class.java.getDeclaredMethod("organizeShelfEntry",LibraryPanel.Entry::class.java).apply{isAccessible=true}
            fun choose(which:Int):android.app.AlertDialog{
                method.invoke(activity,entry)
                val dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                dialog.listView.performItemClick(dialog.listView,which,which.toLong())
                shadowOf(Looper.getMainLooper()).idle()
                return org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            }
            choose(0);assertTrue(ShelfOrganization.get(context,book.id).favorite)
            val states=choose(1)
            states.listView.performItemClick(states.listView,3,3L);shadowOf(Looper.getMainLooper()).idle()
            assertEquals(ShelfOrganization.Status.FINISHED,ShelfOrganization.get(context,book.id).status)
            val new=choose(3)
            val edit=views(new.window!!.decorView).filterIsInstance<android.widget.EditText>().single()
            edit.setText("Investment legends")
            new.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick();shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("Investment legends"),ShelfOrganization.get(context,book.id).collections)
            assertArrayEquals(before,book.file.readBytes())
            assertArrayEquals(before,distinct.readBytes())
        }finally{controller.pause().stop().destroy()}
    }
}
