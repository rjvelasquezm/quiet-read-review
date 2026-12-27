package com.quietpixel.readiumlab

import android.content.Intent
import android.os.SystemClock
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.json.JSONObject
import java.io.File
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/** Runs the release-like real app on a clean Android 17 device, not a simulation.
 * The included original, synthetic sample is the only book read. No user data.
 * A nonzero PCM sample confirmed by the real AudioTrack playback head
 * is digital playback evidence only, not an acoustic measurement of the
 * device speaker or independently transcribed speech. Save bounded synthetic
 * WAV excerpts for review; do not claim acoustic acceptance from logs. */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalReadiumApi::class)
class PhysicalNarrationAcceptanceTest {
    private val instr=InstrumentationRegistry.getInstrumentation()
    private val device=UiDevice.getInstance(instr)
    private lateinit var activity:MainActivity
    private val pcm=DiagnosticPcmCapture()
    private fun click(selector:BySelector,timeout:Long=40_000):Long {
        val node=device.wait(Until.findObject(selector),timeout)
        assertNotNull("Could not find expected reader control: $selector",node)
        val at=SystemClock.elapsedRealtime()
        node!!.click()
        return at
    }
    private fun <T> onMain(action:()->T):T {
        var result:Result<T>?=null
        instr.runOnMainSync{result=runCatching(action)}
        return result!!.getOrThrow()
    }
    private fun field(name:String):Any? =
        MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}.get(activity)
    private data class Snapshot(val phase:NarrationService.Phase?,val audible:Locator?,val visible:Locator?,val mode:Int,val detail:String)
    private fun snapshot():Snapshot=onMain{
        val port=field("port") as? NarrationService.Port
        val visual=field("visual") as? EpubNavigatorFragment
        val state=port?.state?.value
        Snapshot(state?.phase,state?.audible,visual?.currentLocator?.value,field("mode") as Int,state?.detail.orEmpty())
    }
    private fun waitUntil(label:String,timeout:Long,condition:(Snapshot)->Boolean):Snapshot{
        val deadline=SystemClock.elapsedRealtime()+timeout
        var last=snapshot()
        while(SystemClock.elapsedRealtime()<deadline){
            last=snapshot()
            if(last.phase==NarrationService.Phase.ERROR)fail("Narration error while $label: ${last.detail}")
            if(condition(last))return last
            SystemClock.sleep(250)
        }
        fail("Timed out: $label, phase=${last.phase} detail=${last.detail}");error("unreachable")
    }
    private data class Progress(val ranges:Int,val pages:Int,val longestGapMs:Long,val longestHeadObservationGapMs:Long)
    private fun observe(ms:Long,label:String):Progress{
        val ranges=linkedSetOf<Locator>();val pages=linkedSetOf<Pair<String,Double?>>()
        var last:Locator?=null;var lastChange=0L;var longest=0L
        var lastPcm=pcm.mark()
        var lastHeadChange=SystemClock.elapsedRealtime();var longestHead=0L
        val deadline=SystemClock.elapsedRealtime()+ms
        while(SystemClock.elapsedRealtime()<deadline){
            val s=snapshot()
            assertNotEquals("Narration stopped with error: ${s.detail}",NarrationService.Phase.ERROR,s.phase)
            assertNotEquals("Unexpected end of fixture",NarrationService.Phase.ENDED,s.phase)
            val now=SystemClock.elapsedRealtime()
            if(pcm.advancedAfter(lastPcm)){
                longestHead=maxOf(longestHead,now-lastHeadChange);lastHeadChange=now;lastPcm=pcm.mark()
            }
            s.audible?.let{
                ranges.add(it)
                if(it!=last){
                    if(lastChange!=0L)longest=maxOf(longest,now-lastChange)
                    lastChange=now;last=it
                }
            }
            s.visible?.let{pages.add(it.href.toString().substringBefore('#') to it.locations.progression)}
            SystemClock.sleep(250)
        }
        if(lastChange!=0L)longest=maxOf(longest,SystemClock.elapsedRealtime()-lastChange)
        longestHead=maxOf(longestHead,SystemClock.elapsedRealtime()-lastHeadChange)
        Log.i("QuietAcceptance","$label locator ranges=${ranges.size} pages=${pages.size} longestLocatorGapMs=$longest longestHeadObservationGapMs=$longestHead (not acoustic)")
        return Progress(ranges.size,pages.size,longest,longestHead)
    }
    private fun waitForFreshPcm(mark:DiagnosticPcmCapture.Mark,clicked:Long,budgetMs:Long,label:String):DiagnosticPcmCapture.StreamEvidence{
        val end=SystemClock.elapsedRealtime()+40_000L
        while(SystemClock.elapsedRealtime()<end){
            val s=snapshot()
            assertNotEquals("$label narration error: "+s.detail,NarrationService.Phase.ERROR,s.phase)
            val first=pcm.firstFreshSignal(mark)
            if(first!=null){
                val elapsed=(first.firstSignalMs!!-clicked).coerceAtLeast(0)
                assertTrue("$label digital PCM startup ${elapsed}ms exceeds ${budgetMs}ms",elapsed<=budgetMs)
                assertTrue("$label prior audio still running",pcm.oldStreamsStopped(mark))
                Log.i("QuietAcceptance","$label nonzero PCM reached real head in ${elapsed}ms, track="+first.id+" (not acoustic)")
                return first
            }
            SystemClock.sleep(25)
        }
        error("$label no fresh nonzero PCM reached Android playback head")
    }
    private fun awaitQuiet(label:String,stableMs:Long=750){
        waitUntil("$label PAUSED",15_000){it.phase==NarrationService.Phase.PAUSED}
        val end=SystemClock.elapsedRealtime()+2000
        while(!pcm.quiet()&&SystemClock.elapsedRealtime()<end)SystemClock.sleep(25)
        assertTrue("$label output not paused",pcm.quiet())
        val mark=pcm.mark()
        val stable=SystemClock.elapsedRealtime()+stableMs
        while(SystemClock.elapsedRealtime()<stable){
            assertEquals("$label phase changed while paused",NarrationService.Phase.PAUSED,snapshot().phase)
            assertTrue("$label old/new track playing after pause",pcm.quiet())
            assertFalse("$label playback head progressed while paused",pcm.advancedAfter(mark))
            SystemClock.sleep(25)
        }
    }
    private fun saveDigitalEvidence(){
        val dir=instr.targetContext.getExternalFilesDir(null)?:instr.targetContext.filesDir
        File(dir,"quiet-physical-narration-digital.json").writeText(
            JSONObject().put("acousticVerified",false).put("evidence","Synthetic PCM and Android playback head only")
                .put("completeTrace",pcm.completeTrace()).put("pcmTrace",pcm.summary())
                .put("headConfirmedDigitalWav",pcm.digitalExcerpts()).toString())
    }
    @Test fun realPixelPlaybackFollowsTextAndSurvivesHandoffs(){
        assertEquals("Require exactly Android 17",37,android.os.Build.VERSION.SDK_INT)
        assertEquals("Require exact Pixel 11","Pixel 11",android.os.Build.MODEL)
        val intent=Intent(instr.targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        activity=instr.startActivitySync(intent) as MainActivity
        try{
            click(By.descContains("A Laboratory of Small Decisions"))
            click(By.desc("Open table of contents"))
            click(By.desc("The return"))
            waitUntil("real chapter navigation",40_000){it.visible?.href?.toString()?.contains("next.xhtml")==true}
            // Arm only after exact packaged EPUB is selected; not after
            // merely finding a title/view that a personal book could share.
            pcm.installForSyntheticFixture(instr.targetContext,onMain{field("currentBookId") as? String})
            val firstMarker=pcm.mark()
            val firstClick=click(By.desc("Listen to book"))
            waitForFreshPcm(firstMarker,firstClick,3000,"cold Listen")
            val first=waitUntil("first locator metadata",5000){it.phase==NarrationService.Phase.PLAYING&&it.audible!=null}
            assertTrue("Selected chapter and first locator differ",first.audible!!.href.toString().contains("next.xhtml"))
            val readAlong=observe(100_000,"read-along")
            assertTrue("Read-along has no digitally confirmed playback progress",pcm.advancedAfter(firstMarker))
            assertTrue("Need several distinct locator ranges during digital playback",readAlong.ranges>=6)
            assertTrue("Need actual rendered page progression, not go() acceptance",readAlong.pages>=2)
            assertTrue("Long unexplained in-passage locator stall detected",readAlong.longestGapMs<20_000)
            assertTrue("Long gap without independent PCM head observation",readAlong.longestHeadObservationGapMs<8000)
            val initial=snapshot().audible
            val audioOnlyMarker=pcm.mark()
            click(By.desc("Reader menu"));click(By.text("Listen only"))
            val audioOnly=observe(30_000,"audio-only")
            assertTrue("Audio-only should continue the same narrator",audioOnly.ranges>=2)
            assertTrue("Audio-only mode produced no playback head progress",pcm.advancedAfter(audioOnlyMarker))
            assertNotEquals(initial,snapshot().audible)
            assertTrue("Audio-only head observation stalled",audioOnly.longestHeadObservationGapMs<8000)
            click(By.desc("Reader menu"));click(By.text("Read + listen"))
            waitUntil("read-along rejoin",30_000){it.mode==1&&it.phase==NarrationService.Phase.PLAYING&&it.visible?.href==it.audible?.href}
            click(By.desc("Play or pause narration"))
            awaitQuiet("normal pause")
            val paused=snapshot()
            val resumeMarker=pcm.mark()
            click(By.desc("Play or pause narration"))
            // A second immediate command intentionally races startup, not an
            // eventually-playing check (which hides a missed pause).
            click(By.desc("Play or pause narration"))
            awaitQuiet("rapid resume then pause",1500)
            assertTrue("Rapid commands left old track running",pcm.oldStreamsStopped(resumeMarker))
            val finalResume=pcm.mark()
            val resumedAt=click(By.desc("Play or pause narration"))
            waitForFreshPcm(finalResume,resumedAt,8000,"resume after rapid pause")
            val resumed=waitUntil("fresh locator metadata after resume",10_000){it.phase==NarrationService.Phase.PLAYING&&it.audible!=null}
            assertEquals("Resume changed chapter",paused.audible?.href,resumed.audible?.href)
            click(By.desc("Reader menu"));click(By.text("Read"))
            waitUntil("return to reading",20_000){it.mode==0}
            val quietDeadline=SystemClock.elapsedRealtime()+2000L
            while(!pcm.quiet()&&SystemClock.elapsedRealtime()<quietDeadline)SystemClock.sleep(25)
            assertTrue("Returning to silent reading left audio running",pcm.quiet())
            val silent=pcm.mark()
            SystemClock.sleep(650)
            assertFalse("Stale audio during teardown",pcm.advancedAfter(silent))
            assertTrue("Bounded diagnostic trace overflowed",pcm.completeTrace())
        }finally{
            try{
                onMain{(field("port") as? NarrationService.Port)?.stop();activity.finish()}
                instr.waitForIdleSync()
                // Teardown may post late work. Verify after the real Activity
                // finishes, not solely before requesting finish.
                SystemClock.sleep(650)
                saveDigitalEvidence()
                assertTrue("Activity teardown left audio playing",pcm.quiet())
            }finally{pcm.close()}
        }
    }
}
