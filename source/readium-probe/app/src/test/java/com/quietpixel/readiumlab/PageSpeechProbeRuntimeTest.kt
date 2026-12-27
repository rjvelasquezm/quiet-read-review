package com.quietpixel.readiumlab

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.TextContentTokenizer
import org.readium.r2.shared.publication.services.content.content
import org.readium.r2.shared.util.Language
import org.robolectric.RuntimeEnvironment
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

/** Real Readium 3.4 import and content iterator; viewport geometry is tested
 * independently in Chromium with pinned Readium CSS. All words are synthetic. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class PageSpeechProbeRuntimeTest {
    @Test fun lateAuthoredBlockAndLongTextOffsetResolveThroughActualEpubIterator() = runBlocking {
        val app=RuntimeEnvironment.getApplication()
        val base=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,
            "readium-probe/app/src/test/resources/quiet-pilot-a.epub")
        val synthetic=File(app.cacheDir,"viewport-long-notes.epub")
        val prefix="Earlier words remain before the selected passage ".repeat(2600)
        assertTrue(prefix.split(' ').size>18000)
        val content=buildString {
            append("""<?xml version="1.0" encoding="UTF-8"?><html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops" xml:lang="en"><head><title>Long viewport fixture</title></head><body><h1>Long viewport fixture</h1>""")
            repeat(6200){append("<p>Earlier $it.</p>")}
            append("""<p id="late"><em>Cross</em>word survives <a epub:type="noteref" href="#note" id="return"><sup>77</sup></a> Actual continuation belongs to this page and the next line.</p>""")
            append("<p id=\"long\">$prefix" + "UniqueLateWord marks this passage exactly.</p>")
            append("""<aside epub:type="footnote" id="note"><p>77. Synthetic note, not prose. <a href="#return">Return.</a></p></aside></body></html>""")
        }
        ZipFile(base).use{input ->
            ZipOutputStream(synthetic.outputStream().buffered()).use{output ->
                val entries=input.entries()
                while(entries.hasMoreElements()){
                    val entry=entries.nextElement()
                    val data=if(entry.name=="OEBPS/one.xhtml")content.toByteArray(Charsets.UTF_8)
                        else input.getInputStream(entry).use{it.readBytes()}
                    val replacement=ZipEntry(entry.name)
                    if(entry.name=="mimetype"){
                        replacement.method=ZipEntry.STORED
                        replacement.size=data.size.toLong();replacement.compressedSize=data.size.toLong()
                        replacement.crc=CRC32().apply{update(data)}.value
                    }
                    output.putNextEntry(replacement);output.write(data);output.closeEntry()
                }
            }
        }
        val book=FixtureStore.import(app,Uri.fromFile(synthetic)).book
        val pub=FixtureStore.open(app,book.id)
        try{
            val initial=requireNotNull(pub.locatorFromLink(pub.readingOrder.first()))
            val tokenizer=TextContentTokenizer(language=Language("en"),overrideContentLanguage=false,
                textTokenizerFactory={NarrationPassageTokenizer(it)})
            suspend fun firstSpeech(point:PageSpeechBoundary):String {
                val iterator=requireNotNull(pub.content(point.locator(initial))).iterator()
                repeat(4){
                    val next=iterator.nextOrNull()?:error("No content at authored block")
                    val emitted=tokenizer.tokenize(next).filterIsInstance<Content.TextElement>()
                        .flatMap{it.segments}
                    if(emitted.isNotEmpty())return emitted.first().text
                }
                error("No text at selected block")
            }
            val afterRef=PageSpeechBoundary(901,"Actual continuation belongs to"," ",
                " this page and the next line.","body > p:nth-of-type(6201)")
            val noteText=firstSpeech(afterRef)
            assertTrue(noteText.startsWith("Crossword survives"))
            assertTrue("Actual source iterator retains reference label",noteText.contains("77"))
            val afterOffset=requireNotNull(PageSpeechMatch.find(noteText,afterRef))
            assertEquals(noteText.indexOf(afterRef.quote),afterOffset)
            assertTrue(noteText.substring(afterOffset).startsWith(afterRef.quote))
            assertNull(PageSpeechMatch.find(noteText,PageSpeechBoundary(901,"survives Actual continuation","","")))
            val lateWord=PageSpeechBoundary(1902,"UniqueLateWord marks this passage",prefix.takeLast(55)," exactly.",
                "body > p:nth-of-type(6202)")
            val longText=firstSpeech(lateWord)
            // The parser begins at the selected authored block, which may be
            // much longer than the geometry's 512-character search leaves.
            // No artificial text prefix is returned as the audible target.
            assertTrue(longText.startsWith("Earlier words"))
            val offset=requireNotNull(PageSpeechMatch.find(longText,lateWord))
            assertTrue(offset>100000)
            assertTrue(longText.substring(offset).startsWith(lateWord.quote))
        }finally{pub.close()}
    }
}
