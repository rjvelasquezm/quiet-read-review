package com.quietpixel.readiumlab

import android.net.Uri
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Actual admission path and private store under JVM Android framework simulation.
 * URLs reference intentionally nonexistent values; the test never renders them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class PassiveResourceRuntimeTest {
    private fun makeBook(file:File,text:String,css:String){
        val files=linkedMapOf(
            "mimetype" to "application/epub+zip",
            "META-INF/container.xml" to "<container xmlns='urn:oasis:names:tc:opendocument:xmlns:container'><rootfiles><rootfile full-path='OEBPS/book.opf' media-type='application/oebps-package+xml'/></rootfiles></container>",
            "OEBPS/book.opf" to "<package xmlns='http://www.idpf.org/2007/opf' version='3.0'><metadata/><manifest><item id='chapter' href='chapter.xhtml' media-type='application/xhtml+xml'/><item id='style' href='style.css' media-type='text/css'/></manifest><spine><itemref idref='chapter'/></spine></package>",
            "OEBPS/chapter.xhtml" to "<html xmlns='http://www.w3.org/1999/xhtml'><head><title>Test</title><link rel='stylesheet' href='style.css'/></head><body><p>Synthetic test.</p>"+text+"</body></html>",
            "OEBPS/style.css" to css
        )
        ZipOutputStream(file.outputStream()).use{z->
            for((name,value) in files){
                val bytes=value.toByteArray(Charsets.UTF_8)
                val entry=ZipEntry(name)
                if(name=="mimetype"){entry.method=ZipEntry.STORED;entry.size=bytes.size.toLong();entry.compressedSize=bytes.size.toLong();entry.crc=CRC32().apply{update(bytes)}.value}
                z.putNextEntry(entry);z.write(bytes);z.closeEntry()
            }
        }
    }
    @Test fun unsafeSelectedImportsFailBeforeParserAndOldReceiptIsRevalidated()=runBlocking{
        val context=RuntimeEnvironment.getApplication()
        FixtureStore.ensure(context)
        val sample=FixtureStore.shelf.value.first{it.sample}
        FixtureStore.open(context,sample.id).close()
        val marker=File(sample.file.parentFile,sample.file.name+".admission")
        assertTrue(marker.readText().startsWith("quiet-epub-passive-2\n"))
        marker.writeText("old-policy\n"+sample.id)
        FixtureStore.open(context,sample.id).close()
        assertTrue(marker.readText().startsWith("quiet-epub-passive-2\n"))
        val original=FixtureStore.shelf.value.map{it.id}
        val fixtures=listOf("<img src='https://example.invalid/image.png'/>" to "p{color:navy}",
            "" to "p{background:u\\72l(file:///quiet-test-missing.png)}")
        for((index,fixture) in fixtures.withIndex()){
            val file=File(context.cacheDir,"synthetic-passive-"+index+".epub")
            makeBook(file,fixture.first,fixture.second)
            val bytes=file.readBytes()
            try{
                FixtureStore.import(context,Uri.fromFile(file))
                fail("Unsafe resource entered the library")
            }catch(expected:EpubArchive.ImportError){}
            assertArrayEquals(bytes,file.readBytes())
            FixtureStore.refresh(context)
            assertEquals(original,FixtureStore.shelf.value.map{it.id})
        }
        assertTrue("No partially imported entries",File(context.filesDir,"books").listFiles().orEmpty().none{it.name.startsWith(".import-")})
        assertEquals(sample.id,EpubArchive.hash(sample.file.toPath()))
    }
}
