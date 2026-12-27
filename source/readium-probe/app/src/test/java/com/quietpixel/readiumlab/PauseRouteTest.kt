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
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.*

/** Failing on 0.65 by design: see BUGS-0.65-PAUSE.md. Uses the routes the app itself uses, not nav.pause(). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class PauseRouteTest{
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

    private val bookId="a".repeat(64)
    private fun anchor(href:String)=requireNotNull(Locator.fromJSON(JSONObject().put("href",href).put("type","application/xhtml+xml")))
    @Suppress("UNCHECKED_CAST")
    private fun serviceState(sv:NarrationService)=NarrationService::class.java.getDeclaredField("mutable").apply{isAccessible=true}.get(sv) as MutableStateFlow<NarrationService.ViewState>

    /** Bug 1. An ordinary pause is not a stop: 0.64 kept the timer and the service. */
    @Test fun ordinaryPauseKeepsSleepTimerAndService(){
        val c=Robolectric.buildService(NarrationService::class.java).create();val sv=c.get()
        try{
            val port=sv.onBind(Intent().setAction(NarrationService.ACTION_BIND)) as NarrationService.Port
            val a=anchor("one.xhtml")
            serviceState(sv).value=NarrationService.ViewState(NarrationService.Phase.PLAYING,bookId=bookId,anchor=a,audible=a)
            assertTrue(port.setSleepTimer(30));val deadline=port.state.value.sleepDeadline
            port.pause()
            assertEquals(NarrationService.Phase.PAUSED,port.state.value.phase)
            assertEquals("pausing must not cancel the sleep timer",deadline,port.state.value.sleepDeadline)
            assertFalse("pausing must not stop the service, or lock-screen and headset Play have nothing to resume",shadowOf(sv).isStoppedBySelf)
        }finally{runCatching{c.destroy()}}
    }

    /** Bug 2. Rebuild a route exactly as NarrationService.resumeFromUi does. */
    private fun resumeAt(text:String,at:Int,end:Int):List<Int>{
        val p=epub("<p>$text</p>")
        var u:Locator?=null;var range=0..0
        runBlocking{
            val it=requireNotNull(p.content(null)).iterator()
            val tok=TextContentTokenizer(language=Language("en"),overrideContentLanguage=false,textTokenizerFactory={NarrationPassageTokenizer(it)})
            while(true){val e=it.nextOrNull()?:break;for(t in tok.tokenize(e))if(t is Content.TextElement)t.segments.forEach{s->
                val o=text.indexOf(s.text);if(at>=o&&at<o+s.text.length){u=s.locator;range=(at-o) until minOf(end-o,s.text.length)}}}
        }
        val a=u!!.copy(text=u!!.text.substring(range)) // same as Readium TtsNavigator.toPosition
        val c=Robolectric.buildService(NarrationService::class.java).create()
        val b=NarrationService::class.java.getDeclaredMethod("resumeBoundary",Locator::class.java).apply{isAccessible=true}.invoke(c.get(),a) as PageSpeechBoundary
        c.destroy()
        val starts=mutableListOf<Int>()
        val real=LocalNeuralProvider(RuntimeEnvironment.getApplication(),{true})
        val prov=object:TtsEngineProvider<LocalSettings,LocalPreferences,LocalEditor,LocalError,LocalVoice> by real{
            override suspend fun createEngine(publication:Publication,initialPreferences:LocalPreferences):Try<TtsEngine<LocalSettings,LocalPreferences,LocalError,LocalVoice>,Error> =
                Try.success(LocalNeuralEngine(RuntimeEnvironment.getApplication(),initialPreferences,{true},{},LocalClipSynthesis{t,_,_,_,_,_->clip(t,text)},LocalPcmOutputFactory{Head(starts)},contextualSpeech=true,initialPage=b))}
        val f=requireNotNull(TtsNavigatorFactory(RuntimeEnvironment.getApplication(),p,prov,{NarrationPassageTokenizer(it)}))
        val nav=onMain{f.createNavigator(object:TtsNavigator.Listener{override fun onStopRequested(){}},b.iteratorLocator(a),LocalPreferences(Language("en"))).getOrElse{error(it.message)}}
        try{nav.play();pump(4000)}finally{onMain{nav.close()};pump(200);p.close()}
        return starts
    }
    private val long=listOf("The harbour was quiet when the first boats came home.","Nobody on the wall spoke or waved to them.","Anna counted the lanterns one by one until the last.",
        "There should have been nine but she saw only eight.","Her brother stood beside her and said the number aloud.","Then the ninth light rose slowly behind the breakwater.",
        "It was late and the lamp burned low in there.","She turned away from the window and sat down again.").joinToString(" ")
    /** Control: passes on 0.65. */
    @Test fun rebuiltRouteResumesMidPassage(){
        val at=long.indexOf("Her brother")
        assertEquals(at,resumeAt(long,at,long.indexOf("the number")).firstOrNull())
    }
    @Test fun rebuiltRouteResumesAtTheStartOfALaterPassage(){
        val at=long.indexOf("It was late")
        assertEquals("Play after Pause must make sound at the paused word",at,resumeAt(long,at,long.indexOf("low in there")).firstOrNull())
    }

    /** Bug 3. Production order since 0.65: PCM is cached first, word marks arrive later. */
    @Test fun replayCacheKeepsAudioWhoseMarksArriveLater(){
        val cache=ContextAudioCache();cache.adopt("b")
        val k=ContextAudioCache.Key("b","one two","en",1f,0,LocalBackend.BUNDLED)
        val clip=SupertonicNarrator.Clip(ShortArray(1000){1},8000)
        cache.put(k,clip)
        clip.publishMarks(listOf(SpeechAlignment.Mark(0,3,10)),AtomicBoolean(false))
        assertSame("audio offered before its marks must still be reusable",clip,cache.get(k))
        assertEquals(1,cache.get(k)!!.marks.size)
    }
}
