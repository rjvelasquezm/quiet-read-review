package com.quietpixel.readiumlab

import android.app.AlertDialog
import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.navigator.HyperlinkNavigator
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class InternalLinkRuntimeTest{
    private fun link(href:String)=requireNotNull(Link.fromJSON(JSONObject().put("href",href).put("type","application/xhtml+xml")))
    private fun fixture(label:String):File{
        val app=RuntimeEnvironment.getApplication()
        val original=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-nested-toc.epub")
        val target=File(app.cacheDir,"internal-link-$label.epub")
        java.util.zip.ZipFile(original).use{z->java.util.zip.ZipOutputStream(target.outputStream()).use{out->
            out.setComment("Distinct original synthetic internal link test $label")
            for(e in z.entries().toList()){
                val entry=java.util.zip.ZipEntry(e.name)
                if(e.name=="mimetype"){entry.method=java.util.zip.ZipEntry.STORED;entry.size=e.size;entry.compressedSize=e.size;entry.crc=e.crc}
                out.putNextEntry(entry);z.getInputStream(e).use{it.copyTo(out)};out.closeEntry()
            }
        }}
        return target
    }
    @Test fun actualLocalNoteAndBackReferenceResolveWithoutGuessingOrLeavingBook()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val book=FixtureStore.import(app,Uri.fromFile(fixture("route"))).book
        val pub=FixtureStore.open(app,book.id)
        try{
            val contents=ChapterCatalog.read(pub)
            val origin=contents.entries[0].locator
            val base=origin.href.toString().substringBefore('#')
            val note=InternalLinkRoute.candidate(pub,link("$base#note"),origin)!!
            val target=InternalLinkRoute.verify(pub,note)!!
            assertEquals(base,target.href.toString().substringBefore('#'))
            assertEquals("note",ReadingExtent.fragment(target))
            val back=InternalLinkRoute.candidate(pub,link("#return"),target)!!
            assertEquals("return",ReadingExtent.fragment(InternalLinkRoute.verify(pub,back)!!))
            val detour=ReadingDetour()
            detour.remember(book.id,origin);detour.remember(book.id,target)
            assertEquals(origin,detour.target(book.id));assertNull(detour.target("other-edition"))
            val other=InternalLinkRoute.candidate(pub,link(contents.entries.last().locator.href.toString()),origin)!!
            assertNotNull(InternalLinkRoute.verify(pub,other))
            val bad=InternalLinkRoute.candidate(pub,link("$base#missing-id"),origin)!!
            assertNull(InternalLinkRoute.verify(pub,bad))
            assertNull(InternalLinkRoute.candidate(pub,link("https://example.invalid/foo#note"),origin))
            assertNull(InternalLinkRoute.candidate(pub,link("not-in-spine.xhtml#note"),origin))
            assertNull(InternalLinkRoute.candidate(pub,link("#note"),null))
        }finally{pub.close()}
    }
    @Test fun plainNotePreviewAndExplicitDialogButtonsNeverLoadHTML(){
        val html="""<p>Note <em>text.</em> <a href="https://example.invalid/test">Reference</a></p>
            <script>BAD SCRIPT</script><img src="https://example.invalid/no"><p hidden>BAD HIDDEN</p><p>Second paragraph.</p>"""
        val note=AuthorNote.preview(html)!!
        assertTrue(note.text.contains("Note text."));assertTrue(note.text.contains("Reference"))
        assertTrue(note.text.contains("Second paragraph"))
        assertFalse(note.text.contains("BAD"));assertFalse(note.text.contains("https://"))
        assertNull(AuthorNote.preview("<script>BAD</script>"))
        assertTrue(AuthorNote.preview("<p>"+"word ".repeat(20_000)+"</p>")!!.truncated)
        val controller=Robolectric.buildActivity(android.app.Activity::class.java).setup()
        try{
            val activity=controller.get()
            var calls=0
            val dialog=AuthorNote.show(activity,ReaderStyle.Paper.NIGHT,note){calls++}
            assertEquals(0,calls)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(0,calls)
            val second=AuthorNote.show(activity,ReaderStyle.Paper.PAPER,note){calls++}
            second.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(1,calls)
            val unavailable=AuthorNote.show(activity,ReaderStyle.Paper.PAPER,note)
            assertEquals(android.view.View.GONE,unavailable.getButton(AlertDialog.BUTTON_NEUTRAL).visibility)
            unavailable.dismiss()
        }finally{controller.pause().stop().destroy()}
    }
    @Test fun actualActivityFootnoteCallbackKeepsOriginalReadingPosition()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val book=FixtureStore.import(app,Uri.fromFile(fixture("callback"))).book
        val pub=FixtureStore.open(app,book.id)
        val origin=ChapterCatalog.read(pub).entries.first().locator
        FixtureStore.position(book.id,origin)
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            fun field(name:String,value:Any?){MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}.set(activity,value)}
            field("currentBookId",book.id);field("publication",pub);field("shelfOpen",false);field("visible",true)
            fun listener(id:String)=MainActivity::class.java.getDeclaredMethod("footnoteListener",String::class.java).apply{isAccessible=true}.invoke(activity,id) as EpubNavigatorFragment.Listener
            val target=link(origin.href.toString().substringBefore('#')+"#note")
            val footnote=HyperlinkNavigator.FootnoteContext("<p>Original author's note.</p>")
            assertFalse(listener(book.id).shouldFollowInternalLink(target,footnote))
            val dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(dialog)
            assertEquals("Author’s note",org.robolectric.Shadows.shadowOf(dialog).title)
            assertEquals("Go to note",dialog.getButton(AlertDialog.BUTTON_NEUTRAL).text.toString())
            assertEquals(origin,FixtureStore.snapshot(book.id)?.locator)
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
            assertEquals(origin,FixtureStore.snapshot(book.id)?.locator)
            assertFalse(listener("different-edition").shouldFollowInternalLink(target,footnote))
            assertEquals(origin,FixtureStore.snapshot(book.id)?.locator)
        }finally{controller.pause().stop().destroy()}
    }
}
