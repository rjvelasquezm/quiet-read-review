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
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.getOrElse
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class EvidenceRuntimeTest{
    private suspend fun findSpan(id:String,pub:Publication):SourceResolver.Span {
        for(link in pub.readingOrder.take(10)){
            val loc=pub.locatorFromLink(link)?:continue
            val res=pub.get(link)?:continue
            val paragraphs=try{SourceResolver.paragraphs(res.read().getOrElse{byteArrayOf()})}finally{res.close()}
            for(p in paragraphs.filter{it.length>100}){
                val words=p.take(90)
                val span=SourceResolver.selected(id,pub,loc.copy(text=Locator.Text(highlight=words)))?:continue
                if(span.exactText.length>=40)return span
            }
        };error("Fixture lacks suitable exact source passage")
    }
    @Test fun markPersistReconstructAndFindOnlyExplicitOtherBook()=runBlocking{
        val ctx=RuntimeEnvironment.getApplication();FixtureStore.ensure(ctx)
        val sample=FixtureStore.shelf.value.first{it.sample}.id
        val fixture=File(System.getProperty("quiet.externalFixtures"),"Reminiscences.epub")
        assertTrue(fixture.isFile)
        val imported=FixtureStore.import(ctx,Uri.fromFile(fixture)).book.id
        val pub=FixtureStore.open(ctx,imported)
        try{
            RememberedSources.clearCurrent(ctx,imported)
            assertTrue(RememberedSources.current(ctx,imported).isEmpty())
            val span=findSpan(imported,pub)
            assertTrue(RememberedSources.remember(ctx,span))
            val marks=RememberedSources.current(ctx,imported)
            assertEquals(1,marks.size)
            assertEquals(EvidenceLedger.Proof.USER_MARKED,marks.single().proof())
            val f=File(ctx.noBackupFilesDir,"remembered-sources/$imported.qre")
            assertTrue(f.isFile);assertFalse(String(f.readBytes(),Charsets.ISO_8859_1).contains(span.exactText))
            val extracted=SourceResolver.reconstruct(imported,pub,marks.single())!!
            assertEquals(span.exactText,extracted.text())
            assertNull(SourceResolver.reconstruct(sample,pub,marks.single()))
            // A synthetic request uses the exact same terms; actual reader only calls after a validated selection.
            val matches=RememberedSources.related(ctx,sample,span.exactText)
            assertTrue(matches.any{it.source.receipt().book()==imported&&it.source.text()==span.exactText})
            assertTrue(RememberedSources.related(ctx,imported,span.exactText).none{it.source.receipt().book()==imported})
            RememberedSources.forget(ctx,marks.single())
            assertTrue(RememberedSources.current(ctx,imported).isEmpty())
            assertTrue(RememberedSources.remember(ctx,span))
            RememberedSources.clearCurrent(ctx,imported)
            assertTrue(RememberedSources.current(ctx,imported).isEmpty())
        }finally{pub.close()}
    }
}
