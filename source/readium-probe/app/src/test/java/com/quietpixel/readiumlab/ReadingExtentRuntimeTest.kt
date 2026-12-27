package com.quietpixel.readiumlab

import android.net.Uri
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
class ReadingExtentRuntimeTest{
    @Test fun countsRenderedTextAndOnlyUniqueLocalAuthoredAnchors(){
        val html="""<html><head><title>Invisible title</title></head><body>
            <h1 id="begin">One two</h1><p>Three <em>four</em>.</p>
            <p hidden>Hidden extra words</p><p style="display:none">Other hidden words</p>
            <script>Ignore these words</script><aside><p>Do not count</p></aside>
            <p id="next">Five six seven.</p><a id="dupe">eight</a> <a id="dupe">nine</a>
            <p epub:type="footnote">Not counted</p></body></html>"""
        val part=ReadingExtent.parse("one.xhtml",html.toByteArray())!!
        assertEquals(9,part.words)
        assertEquals(0,part.anchors["begin"])
        assertEquals(4,part.anchors["next"])
        assertFalse(part.anchors.containsKey("dupe"))
        assertEquals(2,ReadingExtent.parse("one.xhtml","<body><p>inter<em>national</em> test.</p></body>".toByteArray())!!.words)
        assertNull(ReadingExtent.parse("https://example.com/one.xhtml",html.toByteArray()))
        assertNull(ReadingExtent.parse("one.xhtml",ByteArray(2*1024*1024+1)))
        assertEquals("1 min",ReadingExtent.time(1,240))
        assertEquals("0 min",ReadingExtent.time(0,240))
        assertEquals("1h 1m",ReadingExtent.time(14_401,240))
        assertTrue(runCatching{ReadingExtent.time(100,9999)}.isFailure)
    }
    @Test fun realPublicationEstimatesExactNestedChapterBoundariesWithoutGuessingFromProgression()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-nested-toc.epub")
        val book=FixtureStore.import(app,Uri.fromFile(fixture)).book
        val pub=FixtureStore.open(app,book.id)
        try{
            val catalog=ChapterCatalog.read(pub)
            val extent=requireNotNull(ReadingExtent.read(pub))
            assertTrue(extent.totalWords>100)
            assertEquals("begin",ReadingExtent.fragment(catalog.entries.first().locator))
            assertEquals("return",ReadingExtent.fragment(catalog.entries[1].locator))
            val first=extent.remaining(catalog.entries[0].locator,catalog)!!
            val second=extent.remaining(catalog.entries[1].locator,catalog)!!
            assertEquals("The unopened notebook",first.chapter)
            assertEquals("A marked observation",second.chapter)
            assertTrue(first.wordsRemaining>second.wordsRemaining)
            assertEquals(first.wordsRemaining-second.wordsRemaining,first.chapterWordsRemaining)
            val third=extent.remaining(catalog.entries[2].locator,catalog)!!
            assertEquals("The revealed answer",third.chapter)
            assertEquals(third.wordsRemaining,third.chapterWordsRemaining)
            val root=pub.locatorFromLink(pub.readingOrder.first())!!
            val approximate=root.copy(locations=root.locations.copy(progression=0.45))
            val partial=extent.remaining(approximate,catalog)!!
            assertTrue(partial.wordsRemaining in 1 until extent.totalWords)
            assertNull("Don't infer a nested chapter merely from a resource fraction",partial.chapter)
            assertNull(partial.chapterWordsRemaining)
            val last=pub.locatorFromLink(pub.readingOrder.last())!!
            val end=extent.remaining(last.copy(locations=last.locations.copy(progression=1.0)),catalog)!!
            assertEquals(0,end.wordsRemaining)
            assertEquals("The revealed answer",end.chapter)
        }finally{pub.close()}
    }
    @Test fun nativeLocationPopupShowsAssumedPaceAndOriginalChapterWithoutMoving()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-nested-toc.epub")
        val distinct=File(app.cacheDir,"reading-extent-native.epub")
        java.util.zip.ZipFile(fixture).use{z->java.util.zip.ZipOutputStream(distinct.outputStream()).use{out->
            out.setComment("Distinct original synthetic location popup test")
            for(e in z.entries().toList()){
                val entry=java.util.zip.ZipEntry(e.name)
                if(e.name=="mimetype"){entry.method=java.util.zip.ZipEntry.STORED;entry.size=e.size;entry.compressedSize=e.size;entry.crc=e.crc}
                out.putNextEntry(entry);z.getInputStream(e).use{it.copyTo(out)};out.closeEntry()
            }
        }}
        val book=FixtureStore.import(app,Uri.fromFile(distinct)).book
        val pub=FixtureStore.open(app,book.id)
        val catalog=ChapterCatalog.read(pub)
        val original=catalog.entries[1].locator
        val index=BookPositions.read(pub)
        FixtureStore.position(book.id,original)
        val extent=requireNotNull(ReadingExtent.read(pub))
        val controller=org.robolectric.Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            fun field(name:String,value:Any?){MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}.set(activity,value)}
            field("publication",pub);field("currentBookId",book.id);field("chapterCatalog",catalog)
            field("positions",index);field("readingExtent",extent);field("readingExtentBook",book.id);field("readingExtentChecked",true)
            field("shelfOpen",false)
            MainActivity::class.java.getDeclaredMethod("openLocation").apply{isAccessible=true}.invoke(activity)
            val dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(dialog)
            fun views(v:android.view.View):Sequence<android.view.View> = sequence{
                yield(v);if(v is android.view.ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))
            }
            val root=dialog.window!!.decorView
            val labels=views(root).filterIsInstance<android.widget.TextView>().map{it.text.toString()}.toList()
            assertTrue(labels.any{it.contains("A marked observation")&&it.contains("reading locations remaining")})
            assertTrue(labels.any{it.contains("left in book")&&it.contains("left in this chapter")&&it.contains("not measured")})
            val picker=views(root).filterIsInstance<android.widget.Spinner>().single{it.contentDescription=="Assumed reading words per minute, not tracked"}
            assertEquals(4,picker.adapter.count)
            picker.setSelection(2)
            requireNotNull(picker.onItemSelectedListener).onItemSelected(picker,null,2,2L)
            assertEquals(300,activity.getSharedPreferences("quiet-appearance",android.content.Context.MODE_PRIVATE).getInt("estimate-wpm",0))
            assertEquals(300,BackupSettings.capture(activity).getInt("estimate-wpm"))
            assertTrue(runCatching{BackupSettings.validate(org.json.JSONObject().put("estimate-wpm",9999))}.isFailure)
            val changed=views(root).filterIsInstance<android.widget.TextView>().map{it.text.toString()}.toList()
            assertTrue(changed.any{it.contains("300 words/min; not measured")})
            dialog.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            assertEquals(original,FixtureStore.snapshot(book.id)?.locator)
        }finally{controller.pause().stop().destroy()}
    }

}
