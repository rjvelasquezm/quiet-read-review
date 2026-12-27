package com.quietpixel.readiumlab

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class MultiParagraphRuntimeTest{
    private val hash="a".repeat(64)
    @Test fun exactRangeIncludesParagraphBoundaryAndRejectsAmbiguousOrHidden(){
        val p=listOf("Opening words begin the story.", "One sentence continues.", "Final thought.")
        val span=SourceResolver.matchRange(hash,1,p,"begin the story.\nOne sentence",null,null)!!
        assertEquals(0,span.paragraph);assertEquals(1,span.endParagraph)
        assertEquals("begin the story.\nOne sentence",span.exactText)
        assertEquals(p[0].indexOf("begin"),span.start)
        assertEquals("One sentence".length,span.end)
        assertNull(SourceResolver.match(hash,1,p,span.exactText,null,null))
        assertNull(SourceResolver.prior(p,span))
        val after=SourceResolver.match(hash,1,p,"Final thought.",null,null)!!
        assertTrue(SourceResolver.isBefore(span,after))
        val repeated=listOf("A long different preceding clue. Ending sentence.", "Opening passage.", "Ending sentence. Opening passage.")
        assertNull(SourceResolver.matchRange(hash,0,repeated,"Ending sentence. Opening passage.",null,null))
        val exact=SourceResolver.matchRange(hash,0,repeated,"Ending sentence. Opening passage.","A long different preceding clue.",null)!!
        assertEquals(0,exact.paragraph);assertEquals(1,exact.endParagraph)
        val hidden=SourceResolver.paragraphs("<html><body><p>Visible one.</p><p hidden>Secret excluded.</p><p>Visible two.</p></body></html>".toByteArray())
        assertNull(SourceResolver.matchRange(hash,0,hidden,"Visible one. Secret excluded. Visible two.",null,null))
    }
    private fun fixture(label:String):File{
        val app=RuntimeEnvironment.getApplication()
        val source=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-nested-toc.epub")
        val target=File(app.cacheDir,"multi-paragraph-runtime-$label.epub")
        ZipFile(source).use{z->ZipOutputStream(target.outputStream()).use{out->
            out.setComment("Distinct original synthetic multi paragraph edition $label")
            for(e in z.entries().toList()){
                val entry=ZipEntry(e.name)
                if(e.name=="mimetype"){entry.method=ZipEntry.STORED;entry.size=e.size;entry.compressedSize=e.size;entry.crc=e.crc}
                out.putNextEntry(entry);z.getInputStream(e).use{it.copyTo(out)};out.closeEntry()
            }
        }}
        return target
    }
    @Test fun actualReadiumMultiParagraphAnnotationExportAndExactRestore()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val book=FixtureStore.import(app,Uri.fromFile(fixture("cross"))).book
        val pub=FixtureStore.open(app,book.id)
        try{
            val base=pub.locatorFromLink(pub.readingOrder.first())!!
            val quote="but the possibilities were named.\nThe caretaker could observe the broken clock"
            val locator=base.copy(text=Locator.Text(highlight=quote))
            val span=SourceResolver.selectedRange(book.id,pub,locator)!!
            assertEquals(1,span.paragraph);assertEquals(2,span.endParagraph)
            assertEquals(quote,span.exactText)
            assertNull(SourceResolver.selected(book.id,pub,locator))
            assertTrue(runCatching{RememberedSources.remember(app,span)}.isFailure)
            val marked=Annotations.add(app,book.id,pub,locator,"Cross-paragraph note")
            assertEquals(span,marked.span)
            assertEquals(marked,Annotations.list(app,book.id).single())
            val portable=Annotations.portable(app,book.id)
            assertEquals(marked,Annotations.verifyPortable(book.id,pub,portable).single())
            assertTrue(Annotations.export(book.title,listOf(marked)).toString(Charsets.UTF_8).contains(quote))
            assertTrue(Annotations.remove(app,book.id,marked.id))
            assertEquals(1,Annotations.mergeVerified(app,book.id,pub,portable).added)
            assertEquals(marked,Annotations.list(app,book.id).single())
            val state=FixtureStore.State(book.id,locator,ready=true,writable=true)
            val incoming=ProgressAdapter.read(book.id,ProgressAdapter.export(book.id,state).inputStream())
            assertEquals(locator,ProgressAdapter.preview(book.id,pub,FixtureStore.State(book.id,ready=true,writable=true),incoming,PortableProgress.CursorChoice.KEEP_LOCAL).cursor)
        }finally{pub.close()}
    }
    @Test fun versionOneAnnotationCanStillBeVerifiedAndMigrated()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val book=FixtureStore.import(app,Uri.fromFile(fixture("legacy"))).book
        val pub=FixtureStore.open(app,book.id)
        try{
            val single=BookSearch.find(pub,"broken clock").hits.single().locator
            val mark=Annotations.add(app,book.id,pub,single,"Legacy note")
            val portable=JSONObject(Annotations.portable(app,book.id).toString(Charsets.UTF_8))
            val root=JSONObject(portable.getString("payload"));root.put("version",1)
            val items=root.getJSONArray("marks")
            // Keep only this legacy single-paragraph mark; a real v1 archive cannot contain a cross-paragraph mark.
            val item=(0 until items.length()).map{items.getJSONObject(it)}.single{it.getString("id")==mark.id}
            item.remove("endParagraph");root.put("marks",org.json.JSONArray().put(item))
            val payload=root.toString()
            val sha=MessageDigest.getInstance("SHA-256").digest(payload.toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it.toInt() and 255)}
            val legacy=JSONObject().put("payload",payload).put("sha256",sha).toString().toByteArray()
            assertEquals(mark,Annotations.verifyPortable(book.id,pub,legacy).single())
            assertTrue(Annotations.remove(app,book.id,mark.id))
            assertEquals(1,Annotations.mergeVerified(app,book.id,pub,legacy).added)
            assertTrue(Annotations.list(app,book.id).contains(mark))
        }finally{pub.close()}
    }
}
