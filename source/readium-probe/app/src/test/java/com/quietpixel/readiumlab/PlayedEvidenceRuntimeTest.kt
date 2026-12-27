package com.quietpixel.readiumlab

import kotlinx.coroutines.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.util.getOrElse

/** Simulated callback and real EPUB resource/ledger. Does not play audio or test actual output head. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class PlayedEvidenceRuntimeTest {
    @Test fun optedInReceiptsCurrentCursorAndClearRejectQueued()=runBlocking{
        val ctx=RuntimeEnvironment.getApplication();FixtureStore.ensure(ctx)
        val book=FixtureStore.shelf.value.first{it.sample}.id
        val pub=FixtureStore.open(ctx,book)
        var found:SourceResolver.Span?=null
        var anchor:Locator?=null
        for(link in pub.readingOrder){
            val base=pub.locatorFromLink(link)?:continue
            val resource=pub.get(link)?:continue
            val paras=try{SourceResolver.paragraphs(resource.read().getOrElse{byteArrayOf()})}finally{resource.close()}
            val full=paras.firstOrNull{it.length>100}?:continue
            val loc=base.copy(text=Locator.Text(highlight=full.take(90)))
            val span=SourceResolver.selected(book,pub,loc)?:continue
            found=span;anchor=loc;break
        }
        val span=found?:error("No exact synthetic passage")
        val locator=anchor?:error("No locator")
        val earlyText=span.exactText.take(35)
        val early=span.copy(end=span.start+earlyText.length,exactText=earlyText)
        val laterText=span.exactText.substring(40,80)
        val later=span.copy(start=span.start+40,end=span.start+80,exactText=laterText)
        val workerScope=CoroutineScope(SupervisorJob()+Dispatchers.Default)
        val recorder=CompletedNarrationRecorder(ctx,workerScope,book){true}
        try{
            RememberedSources.clearCurrent(ctx,book)
            RememberedSources.setAudioEnabled(ctx,false)
            assertFalse(RememberedSources.rememberPlayed(ctx,early,RememberedSources.audioState(ctx).revision))
            recorder.offer(span.exactText,span.exactText,true,locator)
            assertTrue(RememberedSources.current(ctx,book).isEmpty())
            RememberedSources.setAudioEnabled(ctx,true)
            val revision=RememberedSources.audioState(ctx).revision
            assertTrue(RememberedSources.rememberPlayed(ctx,early,revision))
            assertTrue(RememberedSources.remember(ctx,later))
            val eligible=RememberedSources.earlier(ctx,book,later)
            assertEquals(1,eligible.size);assertEquals(EvidenceLedger.Proof.AUDIO_COMPLETED,eligible[0].proof())
            assertEquals(earlyText,SourceResolver.reconstruct(book,pub,eligible[0])!!.text())
            // Clearing played evidence preserves explicit marks and invalidates older queued revisions.
            RememberedSources.clearPlayed(ctx,book)
            val kept=RememberedSources.current(ctx,book)
            assertEquals(1,kept.size);assertEquals(EvidenceLedger.Proof.USER_MARKED,kept.single().proof())
            assertFalse(RememberedSources.rememberPlayed(ctx,early,revision))
            // Simulated completed callback: correct active utterance and same immutable source.
            recorder.offer(span.exactText,"wrong utterance",true,locator)
            recorder.offer(span.exactText,span.exactText,false,locator)
            recorder.offer(span.exactText,span.exactText,true,locator)
            withTimeout(5000){
                while(RememberedSources.current(ctx,book).none{it.proof()==EvidenceLedger.Proof.AUDIO_COMPLETED})delay(25)
            }
            val played=RememberedSources.current(ctx,book).single{it.proof()==EvidenceLedger.Proof.AUDIO_COMPLETED}
            assertEquals(span.exactText,SourceResolver.reconstruct(book,pub,played)!!.text())
        }finally{
            recorder.close();workerScope.cancel();pub.close()
            RememberedSources.setAudioEnabled(ctx,false);RememberedSources.clearCurrent(ctx,book)
        }
    }
}
