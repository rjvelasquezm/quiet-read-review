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
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/** Runs the release-like real app on a clean Android 17 device, not a simulation.
 * The included original, synthetic sample is the only book read. No user data.
 * AudioTrack reaching its hardware playback head is necessary, not an acoustic
 * measurement of the device speaker. Test Lab video/logcat remain evidence. */
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalReadiumApi::class)
class PhysicalNarrationAcceptanceTest {
    private val instr=InstrumentationRegistry.getInstrumentation()
    private val device=UiDevice.getInstance(instr)
    private lateinit var activity:MainActivity
    private fun click(selector:BySelector,timeout:Long=40_000) {
        val node=device.wait(Until.findObject(selector),timeout)
        assertNotNull("Could not find expected reader control: $selector",node)
        node!!.click()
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
    private data class Progress(val ranges:Int,val pages:Int,val longestGapMs:Long)
    private fun observe(ms:Long,label:String):Progress{
        val ranges=linkedSetOf<Locator>();val pages=linkedSetOf<Pair<String,Double?>>()
        var last:Locator?=null;var lastChange=0L;var longest=0L
        val deadline=SystemClock.elapsedRealtime()+ms
        while(SystemClock.elapsedRealtime()<deadline){
            val s=snapshot()
            assertNotEquals("Narration stopped with error: ${s.detail}",NarrationService.Phase.ERROR,s.phase)
            assertNotEquals("Unexpected end of fixture",NarrationService.Phase.ENDED,s.phase)
            val now=SystemClock.elapsedRealtime()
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
        Log.i("QuietAcceptance","$label ranges=${ranges.size} pages=${pages.size} longestGapMs=$longest")
        return Progress(ranges.size,pages.size,longest)
    }
    @Test fun realPixelPlaybackFollowsTextAndSurvivesHandoffs(){
        assertEquals("Require exactly Android 17",37,android.os.Build.VERSION.SDK_INT)
        val intent=Intent(instr.targetContext,MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        activity=instr.startActivitySync(intent) as MainActivity
        try{
            click(By.descContains("A Laboratory of Small Decisions"))
            click(By.desc("Open table of contents"))
            click(By.desc("The return"))
            waitUntil("real chapter navigation",40_000){it.visible?.href?.toString()?.contains("next.xhtml")==true}
            click(By.desc("Listen to book"))
            waitUntil("first native audible phrase",90_000){it.phase==NarrationService.Phase.PLAYING&&it.audible!=null}
            val readAlong=observe(100_000,"read-along")
            assertTrue("Need several distinct actually played ranges",readAlong.ranges>=6)
            assertTrue("Need actual rendered page progression, not go() acceptance",readAlong.pages>=2)
            assertTrue("Long unexplained in-passage stall detected",readAlong.longestGapMs<20_000)
            val initial=snapshot().audible
            click(By.desc("Reader menu"));click(By.text("Listen only"))
            val audioOnly=observe(30_000,"audio-only")
            assertTrue("Audio-only should continue the same narrator",audioOnly.ranges>=2)
            assertNotEquals(initial,snapshot().audible)
            click(By.desc("Reader menu"));click(By.text("Read + listen"))
            waitUntil("read-along rejoin",30_000){it.mode==1&&it.phase==NarrationService.Phase.PLAYING&&it.visible?.href==it.audible?.href}
            click(By.desc("Play or pause narration"))
            val paused=waitUntil("pause",15_000){it.phase==NarrationService.Phase.PAUSED}
            SystemClock.sleep(3000)
            assertEquals("Paused cursor must remain stable",paused.audible,snapshot().audible)
            click(By.desc("Play or pause narration"))
            waitUntil("resume",60_000){it.phase==NarrationService.Phase.PLAYING&&it.audible!=null}
            click(By.desc("Reader menu"));click(By.text("Read"))
            waitUntil("return to reading",20_000){it.mode==0}
        }finally{
            onMain{activity.finish()}
        }
    }
}
