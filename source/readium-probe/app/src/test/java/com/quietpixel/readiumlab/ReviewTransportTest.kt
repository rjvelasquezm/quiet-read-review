package com.quietpixel.readiumlab

import android.content.Intent
import android.net.Uri
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.navigator.media.tts.*
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.*
import org.readium.r2.shared.publication.services.content.*
import org.readium.r2.shared.util.*
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.epub.EpubParser
import org.robolectric.*
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.*
import java.io.File
import java.util.Collections
import java.util.concurrent.TimeUnit
import java.util.zip.*

/** Assertions adapted from the independent review, using actual Readium 3.4 navigator and simulated PCM head. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class ReviewTransportTest{
    private fun epub(body:String,language:String="en"):Publication=runBlocking{
        val f=File.createTempFile("review",".epub")
        ZipOutputStream(f.outputStream()).use{z->
            fun put(n:String,s:String){z.putNextEntry(ZipEntry(n));z.write(s.toByteArray());z.closeEntry()}
            put("mimetype","application/epub+zip")
            put("META-INF/container.xml","""<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="c.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            put("c.opf","""<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="i">x</dc:identifier><dc:title>t</dc:title><dc:language>$language</dc:language></metadata><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="a"/></spine></package>""")
            put("a.xhtml","""<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" xml:lang="$language" lang="$language"><head><title>t</title></head><body>$body</body></html>""")
        }
        val c=RuntimeEnvironment.getApplication();val h=DefaultHttpClient()
        val a=AssetRetriever(c.contentResolver,h).retrieve(f.toUrl(isDirectory=false)).getOrElse{error(it.toString())}
        PublicationOpener(EpubParser(h),emptyList()).open(a,allowUserInteraction=false).getOrElse{error(it.toString())}
    }

    private fun base(p:Publication)=requireNotNull(p.locatorFromLink(p.readingOrder[0]))
    private inner class Head(private val starts:MutableList<Int>):LocalPcmOutput{
        var w=0L;var t0=0L;var live=false
        private var firstSample:Int?=null
        override fun fitShortClip(frames:Int){}
        override fun write(data:ShortArray,offset:Int,count:Int):Int{
            if(count>0&&firstSample==null)firstSample=data[offset].toInt()-1
            w+=count;return count
        }
        override fun play(){live=true;t0=SystemClock.elapsedRealtime();starts+=requireNotNull(firstSample)}
        override val playing get()=live
        override val head get()=minOf(w,(SystemClock.elapsedRealtime()-t0)*8)
        override fun pause(){live=false};override fun release(){live=false}
    }
    /** Encode each synthetic PCM frame with its source character offset: this
     * independently checks which source PCM was queued, not just onRange. */
    private fun clip(t:String,source:String):SupertonicNarrator.Clip {
        val at=source.indexOf(t)
        check(at>=0&&source.lastIndexOf(t)==at){"Synthesis text is not uniquely in fixture: $t"}
        return SupertonicNarrator.Clip(ShortArray(t.length*480){(at+it/480+1).toShort()},8000,Regex("[\\p{L}\\p{N}]+").findAll(t).map{SpeechAlignment.Mark(it.range.first,it.range.last+1,it.range.first*480+1)}.toList())
    }
    private fun pump(ms:Long){val n=ms/20;for(i in 0 until n){shadowOf(Looper.getMainLooper()).idleFor(20,TimeUnit.MILLISECONDS);if(i%5==0L)Thread.sleep(1)}}
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun <T> onMain(f:suspend()->T):T{
        val d=CoroutineScope(Dispatchers.Main).async{f()};val end=System.currentTimeMillis()+20000
        while(!d.isCompleted&&System.currentTimeMillis()<end){shadowOf(Looper.getMainLooper()).idle();Thread.sleep(2)}
        return d.getCompleted()
    }
    @Test fun c_pauseThenPlayThroughRealReadiumNavigator(){
        val s=listOf("The harbour was quiet when the first boats came home.","Nobody on the wall spoke or waved to them.","Anna counted the lanterns one by one until the last.","There should have been nine but she saw only eight.",
            "Her brother stood beside her and said the number aloud.","Then the ninth light rose slowly behind the breakwater.")
        val text=s.joinToString(" ");val source="$text After."
        val p=epub("<p>$text</p><p>After.</p>");val at=text.indexOf("Her brother")
        val b=PageSpeechBoundary(0,"Her brother stood beside",text.substring(at-55,at),text.substring(at+24,at+70),"body > p:nth-of-type(1)")
        val synth=Collections.synchronizedList(mutableListOf<String>())
        val starts=mutableListOf<Int>();val heads=mutableListOf<Head>()
        lateinit var engine:LocalNeuralEngine
        val real=LocalNeuralProvider(RuntimeEnvironment.getApplication(),{true})
        val prov=object:TtsEngineProvider<LocalSettings,LocalPreferences,LocalEditor,LocalError,LocalVoice> by real{
            override suspend fun createEngine(publication:Publication,initialPreferences:LocalPreferences):Try<TtsEngine<LocalSettings,LocalPreferences,LocalError,LocalVoice>,Error> =
                Try.success(LocalNeuralEngine(RuntimeEnvironment.getApplication(),initialPreferences,{true},{},LocalClipSynthesis{t,_,_,_,_,_->synth.add(t);clip(t,source)},LocalPcmOutputFactory{Head(starts).also{heads+=it}},contextualSpeech=true,initialPage=b,initialBoundaries=listOf(b)).also{engine=it})}
        val f=requireNotNull(TtsNavigatorFactory(RuntimeEnvironment.getApplication(),p,prov,{NarrationPassageTokenizer(it)}))
        val nav=onMain{f.createNavigator(object:TtsNavigator.Listener{override fun onStopRequested(){}},b.locator(base(p)),LocalPreferences(Language("en"))).getOrElse{error(it.message)}}
        val seen=mutableListOf<Int>();val job=CoroutineScope(Dispatchers.Main).launch{nav.location.collect{l->if(l.range!=null)seen+=l.range!!.first}}
        try {
            nav.play();pump(4500)
            assertTrue("initial readium range missing: $seen",seen.isNotEmpty())
            assertEquals("visible page is the first synthesized PCM source",at,starts.first())
            assertEquals(at,seen.first())
            val heard=seen.last()
            assertTrue("must hear additional words before pause: $seen",heard>at)
            assertTrue("must still be in the same long utterance: $seen",heard<text.length)
            nav.pause();pump(600)
            val stoppedStarts=starts.size
            assertTrue("all fake PCM tracks paused after pause",heads.none{it.playing})
            pump(1500);assertEquals("no surprise speech while paused",stoppedStarts,starts.size)
            seen.clear();nav.play();pump(1500)
            assertTrue("resume range missing: synth=$synth",seen.isNotEmpty())
            assertTrue("resume must begin at the last confirmed heard source word, not restart passage; before=$heard after=$seen",
                seen.first()>=heard)
            assertEquals("resumed actual PCM begins at the retained source word",heard,starts[stoppedStarts])
            assertTrue("resume ranges never go backwards across the page",seen.all{it>=heard})
            // Explicit transport navigation invalidates retained position even
            // when the subsequent Readium text is byte-for-byte identical.
            nav.pause();pump(200)
            val beforeNavigation=starts.size
            engine.discardResumeForNavigation()
            pump(200)
            assertEquals(beforeNavigation,starts.size)
            nav.play();pump(900)
            assertEquals("deliberate navigation resets an identical passage",0,starts[beforeNavigation])
        }finally{job.cancel();nav.close();pump(200);p.close()}
    }

    @Test fun unsupportedInlineFrenchUsesConfiguredLocalVoice(){
        val p=epub("""<p><i lang="fr" xml:lang="fr">Bonjour,</i> said the old man, and closed the door.</p>""")
        val b=PageSpeechBoundary(0,"Bonjour,","","","body > p:nth-of-type(1)",startFromResourceBeginning=true)
        val synth=Collections.synchronizedList(mutableListOf<Pair<String,String>>())
        val starts=mutableListOf<Int>()
        val real=LocalNeuralProvider(RuntimeEnvironment.getApplication(),{true})
        val prov=object:TtsEngineProvider<LocalSettings,LocalPreferences,LocalEditor,LocalError,LocalVoice> by real{
            override suspend fun createEngine(publication:Publication,initialPreferences:LocalPreferences):Try<TtsEngine<LocalSettings,LocalPreferences,LocalError,LocalVoice>,Error> =
                Try.success(LocalNeuralEngine(RuntimeEnvironment.getApplication(),initialPreferences,{true},{},LocalClipSynthesis{t,l,_,_,_,_->synth.add(t to l);clip(t,"Bonjour, said the old man, and closed the door.")},LocalPcmOutputFactory{Head(starts)},contextualSpeech=true,initialPage=b,initialBoundaries=listOf(b)))}
        val f=requireNotNull(TtsNavigatorFactory(RuntimeEnvironment.getApplication(),p,prov,{NarrationPassageTokenizer(it)}))
        val nav=onMain{f.createNavigator(object:TtsNavigator.Listener{override fun onStopRequested(){}},b.iteratorLocator(base(p)),LocalPreferences(Language("en"))).getOrElse{error(it.message)}}
        try{
            nav.play();pump(3500)
            assertTrue("foreign inline span itself must reach the supported local voice rather than be skipped or LocalError: $synth",synth.any{it.first.contains("Bonjour")&&it.second=="en"})
            assertTrue("genuine synthesized source PCM must play",starts.firstOrNull()==0)
            assertFalse("unsupported language must not be sent to selected offline synthesis",synth.any{it.second !in setOf("en","es")})
        }finally{nav.close();pump(200);p.close()}
    }

    private val bookId="a".repeat(64)
    private fun anchor(href:String)=requireNotNull(Locator.fromJSON(JSONObject().put("href",href).put("type","application/xhtml+xml")))
    @Suppress("UNCHECKED_CAST")
    private fun serviceState(sv:NarrationService)=NarrationService::class.java.getDeclaredField("mutable").apply{isAccessible=true}.get(sv) as MutableStateFlow<NarrationService.ViewState>

    @Test fun f_sleepTimerOnPageTurn(){
        val c=Robolectric.buildService(NarrationService::class.java).create()
        val sv=c.get();val port=sv.onBind(Intent().setAction(NarrationService.ACTION_BIND)) as NarrationService.Port
        val app=RuntimeEnvironment.getApplication()
        val fixture=File(File(requireNotNull(System.getProperty("quiet.externalFixtures"))).parentFile,"readium-probe/app/src/test/resources/quiet-nested-toc.epub")
        // A unique ZIP comment changes this test edition's digest without
        // changing any authored EPUB content or its validated mimetype entry.
        val isolated=File.createTempFile("review-sleep-swipe",".epub")
        val bytes=fixture.readBytes()
        check(bytes.copyOfRange(bytes.size-22,bytes.size-18).contentEquals(byteArrayOf(0x50,0x4b,0x05,0x06)))
        check(bytes[bytes.size-2]==0.toByte()&&bytes.last()==0.toByte())
        val comment="quiet-review-sleep-timer".toByteArray()
        bytes[bytes.size-2]=comment.size.toByte()
        isolated.writeBytes(bytes+comment)
        val imported=runBlocking{FixtureStore.import(app,Uri.fromFile(isolated)).book}
        isolated.delete()
        val anchors=runBlocking{val pub=FixtureStore.open(app,imported.id);try{ChapterCatalog.read(pub).entries.map{e->e.locator}}finally{pub.close()}}
        val a=anchors.first();val target=anchors.last()
        try{
            serviceState(sv).value=NarrationService.ViewState(NarrationService.Phase.PLAYING,bookId=imported.id,anchor=a,audible=a)
            val now=SystemClock.elapsedRealtime()
            assertTrue(port.setSleepTimer(15));val deadline=port.state.value.sleepDeadline
            assertEquals(now+15*60_000L,deadline)
            port.restartAtPage(imported.id,target,PageSpeechBoundary(1,"x y z","","","body"),emptyList(),true)
            assertEquals("service must not enter terminal error: "+port.state.value.detail,NarrationService.Phase.PREPARING,port.state.value.phase)
            assertEquals("playing page swipe preserves the original monotonic deadline",deadline,port.state.value.sleepDeadline)
            assertEquals("target replaces old source cursor",target,port.state.value.anchor)
        }finally{runCatching{c.destroy()}}
    }
    @Test fun frozenViewportAndPausedSeekPreserveDeadlineWithoutPlaying(){
        val c=Robolectric.buildService(NarrationService::class.java).create()
        val sv=c.get();val port=sv.onBind(Intent().setAction(NarrationService.ACTION_BIND)) as NarrationService.Port
        val a=anchor("one.xhtml");val target=anchor("two.xhtml")
        try{
            serviceState(sv).value=NarrationService.ViewState(NarrationService.Phase.PLAYING,bookId=bookId,anchor=a,audible=a)
            assertTrue(port.setSleepTimer(5));val deadline=port.state.value.sleepDeadline
            port.freezeForPageSeek(bookId)
            assertEquals(deadline,port.state.value.sleepDeadline)
            assertEquals(NarrationService.Phase.PAUSED,port.state.value.phase)
            port.restartAtPage(bookId,target,PageSpeechBoundary(1,"x y z","","","body"),emptyList(),false)
            assertEquals("paused page seek retains the deadline",deadline,port.state.value.sleepDeadline)
            assertEquals(target,port.state.value.anchor)
            assertEquals("paused seek never prepares sound",NarrationService.Phase.PAUSED,port.state.value.phase)
        }finally{runCatching{c.destroy()}}
    }
    @Test fun explicitStopDuringViewportMeasurementCannotRestartSpeech(){
        val c=Robolectric.buildService(NarrationService::class.java).create()
        val sv=c.get();val port=sv.onBind(Intent().setAction(NarrationService.ACTION_BIND)) as NarrationService.Port
        val a=anchor("one.xhtml");val target=anchor("two.xhtml")
        try{
            serviceState(sv).value=NarrationService.ViewState(NarrationService.Phase.PLAYING,bookId=bookId,anchor=a,audible=a)
            port.freezeForPageSeek(bookId)
            port.stop()
            port.restartAtPage(bookId,target,PageSpeechBoundary(1,"x y z","","","body"),emptyList(),true)
            assertEquals(NarrationService.Phase.PAUSED,port.state.value.phase)
            assertEquals(target,port.state.value.anchor)
        }finally{runCatching{c.destroy()}}
    }

    @Test fun canonicalAudibleWordKeepsMeasuredFirstBlockIteratorIdentity(){
        val c=Robolectric.buildService(NarrationService::class.java).create()
        val sv=c.get();val port=sv.onBind(Intent().setAction(NarrationService.ACTION_BIND)) as NarrationService.Port
        val selector="body > p:nth-of-type(1)"
        val a=anchor("one.xhtml").copy(locations=Locator.Locations(otherLocations=mapOf("cssSelector" to selector)),
            text=Locator.Text(before="The old ",highlight="man",after=" closed the door."))
        try{
            serviceState(sv).value=NarrationService.ViewState(NarrationService.Phase.PAUSED,bookId=bookId,anchor=a,audible=a)
            port.visiblePages(bookId,listOf(PageSpeechBoundary(0,"Bonjour,","","",selector,startFromResourceBeginning=true)))
            val method=NarrationService::class.java.getDeclaredMethod("resumeBoundary",Locator::class.java).apply{isAccessible=true}
            val b=method.invoke(sv,a) as PageSpeechBoundary
            assertEquals("man",b.quote)
            assertEquals(selector,b.selector)
            assertTrue(b.startFromResourceBeginning)
            assertTrue(b.iteratorLocator(a).locations.otherLocations.isEmpty())
        }finally{runCatching{c.destroy()}}
    }

    @Test fun sleepTimerExpiringWhileViewportIsMeasuredDoesNotRestartOnDelayedSwipeCommit(){
        val c=Robolectric.buildService(NarrationService::class.java).create()
        val sv=c.get();val port=sv.onBind(Intent().setAction(NarrationService.ACTION_BIND)) as NarrationService.Port
        val a=anchor("one.xhtml");val target=anchor("two.xhtml")
        try{
            serviceState(sv).value=NarrationService.ViewState(NarrationService.Phase.PLAYING,bookId=bookId,anchor=a,audible=a)
            assertTrue(port.setSleepTimer(5))
            shadowOf(Looper.getMainLooper()).idleFor(4,TimeUnit.MINUTES)
            port.freezeForPageSeek(bookId)
            shadowOf(Looper.getMainLooper()).idleFor(1,TimeUnit.MINUTES)
            assertNull(port.state.value.sleepDeadline)
            assertEquals("Sleep timer ended. Press Play to resume.",port.state.value.detail)
            port.restartAtPage(bookId,target,PageSpeechBoundary(1,"x y z","","","body"),emptyList(),true)
            assertEquals("stale playing intent cannot restart after deadline",NarrationService.Phase.PAUSED,port.state.value.phase)
            assertEquals(target,port.state.value.anchor)
        }finally{runCatching{c.destroy()}}
    }
}
