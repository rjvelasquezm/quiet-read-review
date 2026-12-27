package com.quietpixel.readiumlab

import android.net.Uri
import android.app.Activity
import android.widget.LinearLayout
import android.widget.Button
import org.robolectric.Robolectric
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class AnnotationStorageRuntimeTest{
    @Test fun actualSourceHighlightsAndNotesAreDurableDistinctAndExportable()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-nested-toc.epub")
        val imported=FixtureStore.import(app,Uri.fromFile(fixture)).book
        val pub=FixtureStore.open(app,imported.id)
        try{
            val first=BookSearch.find(pub,"Uncertainty and ignorance").hits.single().locator
            val second=BookSearch.find(pub,"broken clock").hits.single().locator
            val mark=Annotations.add(app,imported.id,pub,first,"An initial note.")
            assertEquals(mark,Annotations.list(app,imported.id).single())
            assertEquals(mark,Annotations.add(app,imported.id,pub,first))
            val other=Annotations.add(app,imported.id,pub,second)
            val changed=Annotations.edit(app,imported.id,mark.id,"New thought.")
            assertEquals(mark.id,changed.id);assertEquals(mark.span,changed.span)
            val saved=Annotations.list(app,imported.id)
            assertEquals(2,saved.size)
            val text=Annotations.export("Notebook",saved).toString(Charsets.UTF_8)
            assertTrue(text.contains("Uncertainty and ignorance"));assertTrue(text.contains("New thought."));assertFalse(text.contains("An initial note."))
            val controller=Robolectric.buildActivity(Activity::class.java).setup()
            try{
                val calls=mutableListOf<String>()
                val panel=AnnotationPanel(controller.get(),{calls.add("back")},{calls.add("export")},{calls.add("open:$it")},{calls.add("edit:$it")},{calls.add("remove:$it")})
                controller.get().setContentView(panel)
                panel.show(saved)
                assertTrue(panel.exportButton.isEnabled)
                val row=panel.list.adapter.getView(0,null,panel.list) as LinearLayout
                val actions=row.getChildAt(row.childCount-1) as LinearLayout
                for(i in 0..2)(actions.getChildAt(i) as Button).performClick()
                assertEquals(listOf("open:${other.id}","edit:${other.id}","remove:${other.id}"),calls)
                panel.exportButton.performClick();panel.backButton.performClick()
                assertEquals(listOf("export","back"),calls.takeLast(2))
                panel.show(emptyList());assertFalse(panel.exportButton.isEnabled)
            }finally{controller.pause().stop().destroy()}
            assertTrue(Annotations.remove(app,imported.id,mark.id))
            assertEquals(other,Annotations.list(app,imported.id).single())
            assertTrue(Annotations.list(app,"a".repeat(64)).isEmpty())
            assertArrayEquals(fixture.readBytes(),imported.file.readBytes())
        }finally{pub.close()}
    }
    @Test fun corruptAnnotationFileIsNotSilentlyOverwritten()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val id="b".repeat(64)
        val folder=File(app.noBackupFilesDir,"annotations");folder.mkdirs()
        val target=File(folder,"$id.json");target.writeText("{\"payload\":\"bad\",\"sha256\":\"bad\"}")
        val bytes=target.readBytes()
        assertTrue(runCatching{Annotations.list(app,id)}.isFailure)
        assertTrue(runCatching{Annotations.edit(app,id,"not-an-id","overwrite")}.isFailure)
        assertArrayEquals(bytes,target.readBytes())
    }
}
