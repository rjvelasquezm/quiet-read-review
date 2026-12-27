package com.quietpixel.readiumlab

import android.os.Looper
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.navigator.media.tts.TtsEngine
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.Language
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.util.ArrayDeque
import java.util.concurrent.AbstractExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.TimeUnit

/** Actual engine and PcmStreamPump on the API37 owner Handler; deterministic
 * synthesis and output head, not real audible Android playback. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class SegmentLookaheadRuntimeTest{
    private class ManualWorker:AbstractExecutorService(){
        private val jobs=ArrayDeque<Runnable>()
        var stopped=false
        val size get()=jobs.size
        override fun execute(command:Runnable){if(stopped)throw RejectedExecutionException();jobs.addLast(command)}
        override fun shutdown(){stopped=true}
        override fun shutdownNow():MutableList<Runnable>{stopped=true;return jobs.toMutableList().also{jobs.clear()}}
        override fun isShutdown()=stopped
        override fun isTerminated()=stopped&&jobs.isEmpty()
        override fun awaitTermination(timeout:Long,unit:TimeUnit)=isTerminated()
        fun runOne(){jobs.removeFirst().run()}
        fun runAll(){while(jobs.isNotEmpty())runOne()}
    }
    private class Output:LocalPcmOutput{
        var written=0
        var framesPlayed=0L
        var live=false
        var released=false
        override fun fitShortClip(frames:Int){check(frames>0&&!released)}
        private val perClip=java.util.IdentityHashMap<ShortArray,Int>()
        override fun write(data:ShortArray,offset:Int,count:Int):Int{
            check(!released&&offset==(perClip[data]?:0))
            perClip[data]=offset+count;written+=count;return count
        }
        override fun play(){check(!released);live=true}
        override val playing get()=live
        override val head get()=framesPlayed
        override fun pause(){live=false}
        override fun release(){released=true;live=false}
    }
    private class Rig(private val failSynthesisAt:Int?=null, initial:LocalPreferences=LocalPreferences(),depth:Int=1, initialPage:PageSpeechBoundary?=null,points:List<PageSpeechBoundary> = emptyList(),contextual:Boolean=false,clipFactory:((String)->SupertonicNarrator.Clip)?=null,cache:ContextAudioCache?=null,alignment:AsyncSpeechAlignment?=null,outputWorker:ManualWorker?=null):AutoCloseable{
        val worker=ManualWorker()
        val outputs=mutableListOf<Output>()
        val synthesized=mutableListOf<String>()
        val configs=mutableListOf<String>()
        val events=mutableListOf<String>()
        val proofs=mutableListOf<String>()
        var focused=true
        var startHook:()->Unit={}
        val engine=LocalNeuralEngine(RuntimeEnvironment.getApplication(),initial,{focused},{proofs.add(it)},
            LocalClipSynthesis{text,language,speed,speaker,backend,canceled->
                assertFalse(canceled.get())
                synthesized.add(text)
                configs.add("$language:$speed:$speaker:$backend")
                if(synthesized.size==failSynthesisAt)throw IllegalStateException("synthetic future failure")
                clipFactory?.invoke(text)?:SupertonicNarrator.Clip(ShortArray(50){1000},44100)
            },LocalPcmOutputFactory{rate->
                assertEquals(44100,rate)
                Output().also{outputs.add(it)}
            },worker,depth,contextualSpeech=contextual,initialPage=initialPage,initialBoundaries=points,contextCache=cache,cacheBookId="test-book",alignment=alignment,outputInitWorker=outputWorker)
        init{
            engine.setListener(object:TtsEngine.Listener<LocalError>{
                override fun onStart(requestId:TtsEngine.RequestId){events.add("start:${requestId.value}");startHook()}
                override fun onRange(requestId:TtsEngine.RequestId,range:IntRange){events.add("range:${requestId.value}:${range.first}-${range.last+1}")}
                override fun onInterrupted(requestId:TtsEngine.RequestId){events.add("interrupted:${requestId.value}")}
                override fun onFlushed(requestId:TtsEngine.RequestId){events.add("flushed:${requestId.value}")}
                override fun onDone(requestId:TtsEngine.RequestId){events.add("done:${requestId.value}")}
                override fun onError(requestId:TtsEngine.RequestId,error:LocalError){events.add("error:${requestId.value}:${error.message}")}
            })
        }
        fun speak(id:String,text:String)=engine.speak(TtsEngine.RequestId(id),text,Language("en"))
        fun runWorker(){worker.runOne();shadowOf(Looper.getMainLooper()).idle()}
        fun moveHead(track:Output,frames:Long){
            assertFalse(track.released);assertTrue(frames<=track.written)
            track.framesPlayed=frames
            shadowOf(Looper.getMainLooper()).idleFor(20,TimeUnit.MILLISECONDS)
        }
        fun finishHead(track:Output)=moveHead(track,minOf(track.written.toLong(),(track.framesPlayed/50+1)*50))
        override fun close(){
            engine.close();shadowOf(Looper.getMainLooper()).idle()
            worker.runAll();shadowOf(Looper.getMainLooper()).idle()
        }
    }
    private val longText="https://example.org/reading/"+(1..46).joinToString(""){"chapter-$it/"}
    private fun expectedRanges(id:String,text:String)=SpeechSegments.split(text).map{"range:$id:${it.start()}-${it.end()}"}

    @Test fun actualEngineOverlapsOneSegmentButHeadAloneControlsOrderedRangesAndProof(){
        Rig().use{r->
            assertEquals(3,SpeechSegments.split(longText).size)
            r.speak("old",longText)
            assertEquals(1,r.worker.size);assertTrue(r.outputs.isEmpty())
            r.runWorker()
            assertEquals(1,r.outputs.size);assertEquals(1,r.worker.size)
            assertTrue(r.events.isEmpty());assertTrue(r.proofs.isEmpty())
            val first=r.outputs.single()
            r.runWorker() // prefetch completes before any actual simulated head movement.
            assertEquals(1,r.outputs.size);assertEquals(0,r.worker.size)
            assertTrue(r.events.isEmpty());assertTrue(r.proofs.isEmpty())
            r.moveHead(first,1)
            assertEquals(listOf("start:old",expectedRanges("old",longText)[0]),r.events)
            r.finishHead(first)
            assertFalse(first.released);assertEquals(1,r.outputs.size);assertEquals(1,r.worker.size)
            assertEquals(2,r.events.size)
            r.runWorker() // only third clip; cannot make another output before head.
            assertEquals(1,r.outputs.size);assertEquals(0,r.worker.size)
            r.finishHead(first)
            assertEquals(1,r.outputs.size);assertTrue(r.proofs.isEmpty())
            r.finishHead(first)
            assertEquals(listOf("start:old")+expectedRanges("old",longText)+listOf("done:old"),r.events)
            assertEquals(listOf(longText),r.proofs)
            assertEquals(SpeechSegments.split(longText).map{longText.substring(it.start(),it.end())},r.synthesized)
            shadowOf(Looper.getMainLooper()).idleFor(1100,TimeUnit.MILLISECONDS)
            assertTrue(r.outputs.all{it.released})
        }
    }
    @Test fun actualEnginePrefetchesTwoNormalSentencesWithinPassage(){
        val text="The reader found a clue. The next sentence was surprising. And the third explained why. A fourth followed."
        Rig(depth=2).use{r->
            val phrases=SpeechSegments.narration(text,"en")
            assertEquals(4,phrases.size)
            r.speak("passage",text);r.runWorker()
            assertEquals(1,r.worker.size)
            r.runWorker()
            assertEquals(1,r.worker.size) // use the idle synthesizer for a second future phrase
            r.runWorker()
            assertEquals(3,r.synthesized.size)
            assertEquals(0,r.worker.size)
            assertTrue(r.events.isEmpty())
            r.finishHead(r.outputs.single())
            assertEquals(1,r.outputs.size)
            assertEquals(1,r.worker.size)
            r.runWorker()
            assertEquals(4,r.synthesized.size)
            repeat(3){r.finishHead(r.outputs.single())}
            assertEquals(listOf("start:passage")+phrases.map{"range:passage:${it.start()}-${it.end()}"}+listOf("done:passage"),r.events)
            assertEquals(listOf(text),r.proofs)
        }
    }

    @Test fun manualPageRestartSkipsOldPrefixWithoutAudibleOrCompletionProof(){
        val point=PageSpeechBoundary(9,"Here is the new page","","and its first thought.")
        Rig(initialPage=point,points=listOf(point)).use{r->
            r.speak("previous","An earlier passage.")
            assertTrue(r.outputs.isEmpty());assertTrue(r.synthesized.isEmpty());assertTrue(r.proofs.isEmpty())
            val text="An earlier sentence. Here is the new page and its first thought."
            r.speak("target",text);r.runWorker();r.finishHead(r.outputs.single())
            assertEquals(listOf("Here is the new page and its first thought."),r.synthesized)
            assertEquals(listOf("done:previous","start:target","range:target:21-${text.length}","done:target"),r.events)
            assertTrue(r.proofs.isEmpty())
        }
    }
    @Test fun readySuccessorIsQueuedBeforeCurrentHeadEndsButNoEarlyRange(){
        Rig().use{r->
            val text="First sentence. Second sentence."
            r.speak("continuous",text);r.runWorker();r.runWorker()
            val track=r.outputs.single()
            r.moveHead(track,1)
            assertEquals(100,track.written) // second clip already buffered, one stream.
            assertEquals(listOf("start:continuous","range:continuous:0-15"),r.events)
            r.moveHead(track,50)
            assertEquals(2,r.events.size)
            assertEquals(1,r.outputs.size);assertFalse(track.released)
            r.moveHead(track,51)
            assertEquals("range:continuous:16-32",r.events.last())
            r.moveHead(track,100)
            assertEquals("done:continuous",r.events.last());assertEquals(listOf(text),r.proofs)
        }
    }
    @Test fun exactBoundaryForecastIsUsedOnlyByActualNextRequest(){
        Rig().use{r->
            val first="The first passage."
            val next="The next passage."
            r.speak("first",first);r.runWorker();r.moveHead(r.outputs.single(),1)
            r.engine.warmNext(first,NextNarrationPassage.Forecast(next,Language("en")),r.engine.settings.value)
            assertEquals(1,r.worker.size);r.runWorker()
            assertEquals(listOf(first,next),r.synthesized)
            assertEquals(1,r.outputs.size);assertTrue(r.proofs.isEmpty())
            r.finishHead(r.outputs.single());r.speak("second",next);r.runWorker()
            assertEquals(listOf(first,next),r.synthesized)
            assertEquals(1,r.outputs.size);r.finishHead(r.outputs.single())
            assertEquals(listOf(first,next),r.proofs)
        }
    }
    @Test fun boundaryForecastNeverOverridesDifferentOrCanceledRequest(){
        Rig().use{r->
            val first="The first passage."
            val next="A predicted passage."
            r.speak("first",first);r.runWorker();r.moveHead(r.outputs.single(),1)
            r.engine.warmNext(first,NextNarrationPassage.Forecast(next,Language("en")),r.engine.settings.value)
            r.runWorker();r.engine.stop();r.speak("fresh",next);r.runWorker()
            assertEquals(listOf(first,next,next),r.synthesized)
            r.finishHead(r.outputs[1]);assertEquals(listOf(next),r.proofs)
        }
    }
    @Test fun mismatchedVoiceAndUnexpectedRequestCannotReuseForecast(){
        Rig().use{r->
            val first="The first passage."
            val next="A predicted passage."
            r.speak("first",first);r.runWorker();r.moveHead(r.outputs.single(),1)
            r.engine.warmNext(first,NextNarrationPassage.Forecast(next,Language("en")),r.engine.settings.value)
            r.runWorker();r.finishHead(r.outputs.single());r.engine.submitPreferences(LocalPreferences(speed=1.2f))
            r.speak("fresh",next);r.runWorker()
            assertEquals(listOf(first,next,next),r.synthesized)
            assertEquals("en:1.2:0:BUNDLED",r.configs.last())
            r.finishHead(r.outputs.single());assertEquals(listOf(first,next),r.proofs)
        }
    }
    @Test fun forecastFailureDoesNotInterruptOrBecomeRealFailure(){
        Rig(2).use{r->
            val first="The first passage.";val next="The next passage."
            r.speak("first",first);r.runWorker();r.moveHead(r.outputs.single(),1)
            r.engine.warmNext(first,NextNarrationPassage.Forecast(next,Language("en")),r.engine.settings.value)
            r.runWorker();assertFalse(r.outputs.single().released);assertTrue(r.events.none{it.startsWith("error")})
            r.finishHead(r.outputs.single());r.speak("next",next);r.runWorker();r.finishHead(r.outputs.single())
            assertEquals(listOf(first,next),r.proofs)
        }
    }
    @Test fun optionalBoundaryDoesNotDelayWithinPassageSynthesis(){
        Rig(depth=1).use{r->
            val first="The first sentence. The second sentence. The third sentence."
            val next="The next passage."
            r.speak("first",first);r.runWorker();r.moveHead(r.outputs.single(),1)
            r.engine.warmNext(first,NextNarrationPassage.Forecast(next,Language("en")),r.engine.settings.value)
            r.runWorker();assertEquals(0,r.worker.size)
            r.finishHead(r.outputs.single());r.runWorker()
            assertEquals(1,r.worker.size);r.runWorker()
            assertEquals(listOf("The first sentence.","The second sentence.","The third sentence.",next),r.synthesized)
            assertEquals(1,r.outputs.size);assertTrue(r.proofs.isEmpty())
        }
    }

    @Test fun lateLookaheadDoesNotDuplicateWorkerOrInventNextHead(){
        Rig().use{r->
            r.speak("slow",longText);r.runWorker()
            r.finishHead(r.outputs.single())
            assertEquals(1,r.outputs.size);assertEquals(1,r.worker.size)
            assertEquals(listOf("start:slow",expectedRanges("slow",longText)[0]),r.events)
            assertTrue(r.proofs.isEmpty())
            r.runWorker()
            assertEquals(1,r.outputs.size);assertEquals(1,r.worker.size)
            assertEquals(2,r.events.size)
        }
    }
    @Test fun earlyFutureFailureDoesNotInterruptCurrentSpeechUntilItsHeadEnds(){
        Rig(2).use{r->
            r.speak("fail",longText);r.runWorker()
            r.moveHead(r.outputs.single(),1)
            r.runWorker()
            assertEquals(1,r.outputs.size);assertFalse(r.outputs.single().released)
            assertEquals(listOf("start:fail",expectedRanges("fail",longText)[0]),r.events)
            r.finishHead(r.outputs.single())
            assertTrue(r.outputs.single().released)
            assertEquals("error:fail:Local neural synthesis failed (IllegalStateException).",r.events.last())
            assertFalse(r.events.any{it=="done:fail"});assertTrue(r.proofs.isEmpty());assertEquals(0,r.worker.size)
        }
    }
    @Test fun stopDiscardsReadyPrefetchBeforeNewRequest(){
        Rig().use{r->
            r.speak("old",longText);r.runWorker();r.moveHead(r.outputs.single(),1);r.runWorker()
            r.engine.stop();assertTrue(r.outputs.single().released)
            r.speak("fresh","One short sentence.");r.runWorker()
            assertEquals(2,r.outputs.size);assertEquals("One short sentence.",r.synthesized.last())
            r.finishHead(r.outputs[1])
            assertEquals(listOf("start:old",expectedRanges("old",longText)[0],"interrupted:old","start:fresh","range:fresh:0-19","done:fresh"),r.events)
            assertEquals(listOf("One short sentence."),r.proofs)
        }
    }
    @Test fun stopWhileWorkerReservedRejectsStaleWorkAndNewRequestOwnsOutput(){
        Rig().use{r->
            r.speak("old",longText);r.runWorker();r.moveHead(r.outputs.single(),1)
            assertEquals(1,r.worker.size);r.engine.stop();r.speak("new","Fresh.")
            assertEquals(2,r.worker.size)
            r.runWorker() // old queued work never invokes synthesis.
            assertEquals(1,r.synthesized.size);assertEquals(1,r.outputs.size)
            r.runWorker();assertEquals(2,r.outputs.size);r.finishHead(r.outputs[1])
            assertEquals(listOf("Fresh."),r.proofs)
            assertEquals(listOf("start:old",expectedRanges("old",longText)[0],"interrupted:old","start:new","range:new:0-6","done:new"),r.events)
        }
    }
    @Test fun staleAlreadyPostedPrefetchIsRejectedAfterStopEvenBeforeNewHead(){
        Rig().use{r->
            r.speak("old",longText);r.runWorker()
            // Upcoming clip is computed, callback is posted, but the owner has not accepted it.
            r.worker.runOne()
            r.engine.stop();r.speak("new","Fresh.")
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(listOf("flushed:old"),r.events)
            assertEquals(1,r.outputs.size);assertTrue(r.outputs.single().released)
            r.runWorker();r.finishHead(r.outputs[1])
            assertEquals(listOf("flushed:old","start:new","range:new:0-6","done:new"),r.events)
            assertEquals(listOf("Fresh."),r.proofs)
        }
    }
    @Test fun currentSynthesisErrorDoesNotOpenOutputOrReportProgress(){
        Rig(1).use{r->
            r.speak("broken",longText);r.runWorker()
            assertTrue(r.outputs.isEmpty());assertTrue(r.proofs.isEmpty())
            assertEquals(listOf("error:broken:Local neural synthesis failed (IllegalStateException)."),r.events)
            assertEquals(0,r.worker.size)
        }
    }
    @Test fun focusLossDiscardsAnAlreadyReadyFutureClip(){
        Rig().use{r->
            r.speak("focus",longText);r.runWorker();r.moveHead(r.outputs.single(),1);r.runWorker()
            r.focused=false
            shadowOf(Looper.getMainLooper()).idleFor(20,TimeUnit.MILLISECONDS)
            assertEquals(1,r.outputs.size);assertTrue(r.outputs.single().released)
            assertEquals("error:focus:Audio focus lost.",r.events.last())
            assertTrue(r.proofs.isEmpty())
        }
    }
    @Test fun focusRevocationDuringLateSynthesisNeverStartsFutureOutput(){
        Rig().use{r->
            r.speak("focus",longText);r.runWorker();r.finishHead(r.outputs.single())
            assertEquals(1,r.worker.size);r.focused=false;r.runWorker()
            assertEquals(1,r.outputs.size);assertTrue(r.proofs.isEmpty())
            assertTrue(r.events.last().startsWith("error:focus:Audio focus unavailable"))
        }
    }
    @Test fun impossiblePlaybackHeadDiscardsReadyClipWithoutClaimingItSpoken(){
        Rig().use{r->
            r.speak("bad-head",longText);r.runWorker();r.runWorker()
            val old=r.outputs.single();old.framesPlayed=old.written+1L
            shadowOf(Looper.getMainLooper()).idleFor(20,TimeUnit.MILLISECONDS)
            assertEquals(listOf("error:bad-head:Android playback position became invalid."),r.events)
            assertTrue(old.released);assertEquals(1,r.outputs.size);assertTrue(r.proofs.isEmpty())
        }
    }
    @Test fun prefetchedSegmentsRetainTheRequestVoiceSpeedAndLanguageSnapshot(){
        val old=LocalPreferences(Language("es"),1.4f,8,true,LocalBackend.DEVICE_OFFLINE)
        Rig(initial=old).use{r->
            r.speak("old",longText);r.runWorker()
            r.engine.submitPreferences(LocalPreferences(Language("en"),.8f,2,true,LocalBackend.BUNDLED))
            r.runWorker()
            assertEquals(listOf("es:1.4:8:DEVICE_OFFLINE","es:1.4:8:DEVICE_OFFLINE"),r.configs)
            r.engine.stop();r.speak("new","Fresh.");r.runWorker()
            assertEquals("en:0.8:2:BUNDLED",r.configs.last())
            assertTrue(r.proofs.isEmpty())
        }
    }
    @Test fun realSerialWorkerDiscardsAnInFlightOldModelResultAfterStopAndRestart(){
        val workerDone=java.util.concurrent.Semaphore(0)
        val inFlight=java.util.concurrent.CountDownLatch(1)
        val release=java.util.concurrent.CountDownLatch(1)
        val calls=java.util.concurrent.atomic.AtomicInteger()
        val worker=object:java.util.concurrent.ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,java.util.concurrent.LinkedBlockingQueue<Runnable>()){
            override fun afterExecute(r:Runnable,t:Throwable?){super.afterExecute(r,t);workerDone.release()}
        }
        val outputs=mutableListOf<Output>()
        val events=mutableListOf<String>()
        val proofs=mutableListOf<String>()
        val engine=LocalNeuralEngine(RuntimeEnvironment.getApplication(),LocalPreferences(),{true},{proofs.add(it)},
            LocalClipSynthesis{_,_,_,_,_,_->
                if(calls.incrementAndGet()==2){
                    inFlight.countDown()
                    // Deliberately mimic a native call that returns despite cancellation.
                    check(release.await(10,TimeUnit.SECONDS)){"test latch timed out"}
                }
                SupertonicNarrator.Clip(ShortArray(50){1000},44100)
            },LocalPcmOutputFactory{Output().also{outputs.add(it)}},worker,1)
        try{
            engine.setListener(object:TtsEngine.Listener<LocalError>{
                override fun onStart(requestId:TtsEngine.RequestId){events.add("start:${requestId.value}")}
                override fun onRange(requestId:TtsEngine.RequestId,range:IntRange){events.add("range:${requestId.value}")}
                override fun onInterrupted(requestId:TtsEngine.RequestId){events.add("interrupted:${requestId.value}")}
                override fun onFlushed(requestId:TtsEngine.RequestId){events.add("flushed:${requestId.value}")}
                override fun onDone(requestId:TtsEngine.RequestId){events.add("done:${requestId.value}")}
                override fun onError(requestId:TtsEngine.RequestId,error:LocalError){events.add("error:${requestId.value}")}
            })
            engine.speak(TtsEngine.RequestId("old"),longText,Language("en"))
            assertTrue(workerDone.tryAcquire(10,TimeUnit.SECONDS))
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(inFlight.await(10,TimeUnit.SECONDS))
            val old=outputs.single()
            old.framesPlayed=1;shadowOf(Looper.getMainLooper()).idleFor(20,TimeUnit.MILLISECONDS)
            engine.stop();engine.speak(TtsEngine.RequestId("new"),"Fresh.",Language("en"))
            assertTrue(old.released)
            release.countDown()
            assertTrue(workerDone.tryAcquire(2,10,TimeUnit.SECONDS))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(3,calls.get());assertEquals(2,outputs.size)
            outputs[1].framesPlayed=outputs[1].written.toLong()
            shadowOf(Looper.getMainLooper()).idleFor(20,TimeUnit.MILLISECONDS)
            assertEquals(listOf("start:old","range:old","interrupted:old","start:new","range:new","done:new"),events)
            assertEquals(listOf("Fresh."),proofs)
        }finally{
            release.countDown();engine.close()
            shadowOf(Looper.getMainLooper()).idle()
            assertTrue(worker.awaitTermination(10,TimeUnit.SECONDS))
        }
    }
    private fun timedClip(s:String):SupertonicNarrator.Clip {
        val marks=Regex("\\w+").findAll(s).mapIndexed{i,m->SpeechAlignment.Mark(m.range.first,m.range.last+1,i*1000)}.toList()
        return SupertonicNarrator.Clip(ShortArray(15000){1000},44100,marks)
    }
    @Test fun actualEngineContextualPageBoundaryDoesNotSplitVoiceAndWaitsForRealHead(){
        val text="One two three four five six seven eight nine ten eleven twelve."
        val point=PageSpeechBoundary(2,"five six seven eight","","")
        Rig(points=listOf(point),contextual=true,clipFactory=::timedClip).use{r->
            r.speak("context",text);r.runWorker()
            assertEquals(listOf(text),r.synthesized)
            val track=r.outputs.single()
            r.moveHead(track,1);val before=r.events.size
            r.moveHead(track,4000);assertEquals(before,r.events.size)
            r.moveHead(track,4001)
            val start=text.indexOf("five")
            assertTrue(r.events.last().startsWith("range:context:"+start+"-"))
            assertEquals(1,r.outputs.size)
        }
    }
    @Test fun shortInitialContextStartsImmediatelyWithoutHoldingSpeechForForecast(){
        val first="A title."
        val next="A beautiful afternoon began with a walk along the shore."
        Rig(contextual=true,clipFactory=::timedClip).use{r->
            r.engine.primeInitial(first,NextNarrationPassage.Forecast(next,Language("en")),r.engine.settings.value)
            r.speak("first",first);r.runWorker()
            assertEquals("First prepared PCM must not wait for next paragraph",1,r.outputs.size)
            assertEquals(listOf(first),r.synthesized)
            val track=r.outputs.single();r.moveHead(track,1)
            assertTrue(r.events.any{it.startsWith("range:first:")})
            r.runWorker()
            assertEquals(listOf(first,next),r.synthesized)
            assertTrue(r.events.any{it.startsWith("range:first:")})
            r.moveHead(track,15000)
            r.speak("next",next);r.runWorker()
            assertEquals(listOf(first,next),r.synthesized)
            assertEquals(1,r.outputs.size)
        }
    }
    @Test fun exactPageSeekUsesOriginalContextInsteadOfSynthesizingFragment(){
        val text="One two three four five six seven eight nine ten eleven twelve."
        val point=PageSpeechBoundary(2,"five six seven eight","","")
        val cache=ContextAudioCache()
        cache.adopt("test-book")
        cache.put(ContextAudioCache.Key("test-book",text,"en",1f,0,LocalBackend.BUNDLED),timedClip(text))
        Rig(initialPage=point,points=listOf(point),contextual=true,clipFactory=::timedClip,cache=cache).use{r->
            r.speak("seek",text);r.runWorker()
            assertTrue("Cached original PCM must not resynthesize",r.synthesized.isEmpty())
            val track=r.outputs.single();assertEquals(15000-(4000-2205),track.written)
            r.moveHead(track,1);assertFalse(r.events.any{it.startsWith("range:")})
            r.moveHead(track,2206)
            assertTrue(r.events.last().startsWith("range:seek:"+text.indexOf("five")+"-"))
        }
    }
    @Test fun uncachedManualSeekSynthesizesOnlyTheSelectedSuffixAndNeverHoldsForForecast(){
        val text="One two three four five six seven eight nine ten eleven twelve."
        val point=PageSpeechBoundary(2,"five six seven eight","","")
        val next="A different paragraph follows."
        Rig(initialPage=point,points=listOf(point),contextual=true,clipFactory=::timedClip).use{r->
            r.engine.primeInitial(text,NextNarrationPassage.Forecast(next,Language("en")),r.engine.settings.value)
            r.speak("seek",text);r.runWorker()
            assertEquals(listOf(text.substring(text.indexOf("five"))),r.synthesized)
            val track=r.outputs.single()
            r.moveHead(track,1)
            assertTrue(r.events.last().startsWith("range:seek:"+text.indexOf("five")+"-"))
        }
    }
    @Test fun reentrantStopOnStartCannotEmitOldRangeOrPlayPrefetch(){
        Rig().use{r->
            r.startHook={r.engine.stop()}
            r.speak("old",longText);r.runWorker();r.moveHead(r.outputs.single(),1)
            assertEquals(listOf("start:old","interrupted:old"),r.events)
            assertTrue(r.outputs.single().released)
            r.runWorker()
            assertEquals(1,r.synthesized.size);assertEquals(1,r.outputs.size)
            assertTrue(r.proofs.isEmpty())
        }
    }
    @Test fun exactSelectedWordAfterMoreThan32SdkUtterancesNeverSpeaksPrefix(){
        val point=PageSpeechBoundary(3,"Copper lanterns illuminate","", "", "body > p")
        Rig(initialPage=point).use{r->
            for(i in 0 until 80){
                r.speak("skip$i","Earlier authored sentence $i.")
                assertTrue(r.worker.size==0)
                assertTrue(r.outputs.isEmpty())
                assertTrue(r.events.contains("done:skip$i"))
            }
            r.speak("selected","Copper lanterns illuminate the room.")
            r.runWorker()
            assertEquals(listOf("Copper lanterns illuminate the room."),r.synthesized)
            val out=r.outputs.single()
            r.moveHead(out,1)
            assertTrue(r.events.any{it=="start:selected"})
            assertTrue(r.events.none{it.startsWith("start:skip")})
        }
    }
    @Test fun coldListenWritesPcmBeforeBlockedTimingModelAndSeekDropsOldMarks(){
        val entered=java.util.concurrent.CountDownLatch(1)
        val unblocked=java.util.concurrent.CountDownLatch(1)
        val first=SupertonicNarrator.Clip(ShortArray(50){1000},44100)
        val second=SupertonicNarrator.Clip(ShortArray(50){2000},44100)
        val calls=java.util.concurrent.atomic.AtomicInteger()
        val alignment=AsyncSpeechAlignment{
            object:AsyncSpeechAlignment.AlignmentBackend{
                override fun align(text:String,samples:ShortArray,rate:Int,language:String,canceled:java.util.concurrent.atomic.AtomicBoolean):List<SpeechAlignment.Mark>{
                    if(calls.incrementAndGet()==1){entered.countDown();unblocked.await(5,TimeUnit.SECONDS)}
                    return listOf(SpeechAlignment.Mark(0,text.length,0))
                }
                override fun close(){}
            }
        }
        try{
            Rig(contextual=true,clipFactory={if(it.startsWith("Old"))first else second},alignment=alignment).use{r->
                r.speak("old","Old audio sentence.")
                r.runWorker()
                assertTrue(entered.await(3,TimeUnit.SECONDS))
                val track=r.outputs.single()
                assertTrue(track.playing);assertEquals(50,track.written)
                assertTrue(first.marks.isEmpty())
                r.moveHead(track,1)
                assertTrue(r.events.any{it=="start:old"})
                r.engine.stop() // pause/seek tears down the old route while decode is blocked
                shadowOf(Looper.getMainLooper()).idle()
                assertTrue(track.released)
                r.speak("new","New selected page.")
                r.runWorker()
                val next=r.outputs.last()
                assertTrue(next.playing);assertEquals(50,next.written)
                r.moveHead(next,1)
                assertTrue(r.events.any{it=="start:new"})
                unblocked.countDown()
                assertTrue(first.marks.isEmpty())
            }
        }finally{unblocked.countDown();alignment.close()}
    }

    @Test fun coldOutputInitIsQueuedOffMainAndCanceledBeforeNativeCreation(){
        val output=ManualWorker()
        Rig(outputWorker=output).use{r->
            r.speak("before","A sentence before the seek.")
            r.runWorker()
            assertEquals(1,output.size)
            assertTrue(r.outputs.isEmpty())
            // Neither UI nor synthesis is blocked waiting for track creation.
            r.engine.stop();shadowOf(Looper.getMainLooper()).idle()
            output.runAll();shadowOf(Looper.getMainLooper()).idle()
            assertTrue(r.outputs.isEmpty())
            r.speak("after","The selected sentence.")
            r.runWorker()
            assertTrue(r.outputs.isEmpty())
            output.runAll();shadowOf(Looper.getMainLooper()).idle()
            val track=r.outputs.single();assertTrue(track.playing)
            r.moveHead(track,1)
            assertTrue(r.events.any{it=="start:after"})
            assertFalse(r.events.any{it=="start:before"})
            r.engine.stop();shadowOf(Looper.getMainLooper()).idle()
            assertFalse(track.playing)
            output.runAll();assertTrue(track.released)
        }
        output.runAll()
    }

    @Test fun outputCreatedBeforeTeardownButNotAdoptedIsReleasedAndNeverPlays(){
        val outputWorker=ManualWorker()
        Rig(outputWorker=outputWorker).use{r->
            r.speak("old","Audio track not yet adopted.")
            r.runWorker() // queues creation off UI owner
            outputWorker.runOne() // native creation succeeded; adoption still posted to main
            val track=r.outputs.single()
            assertFalse(track.playing);assertFalse(track.released)
            r.engine.close() // Activity/service teardown clears ordinary engine callbacks
            shadowOf(Looper.getMainLooper()).idle() // independent output completion reclaims the track
            assertTrue(track.released);assertFalse(track.playing)
            assertTrue(r.events.none{it=="start:old"})
        }
        outputWorker.runAll()
    }

}
