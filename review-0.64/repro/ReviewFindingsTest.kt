package com.quietpixel.readiumlab

import android.content.Intent
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.*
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

/** Observational: prints what the unmodified production classes do. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class ReviewFindingsTest{
    private fun out(s:String)=println("REVIEW "+s)
    private fun epub(body:String):Publication=runBlocking{
        val f=File.createTempFile("review",".epub")
        ZipOutputStream(f.outputStream()).use{z->
            fun put(n:String,s:String){z.putNextEntry(ZipEntry(n));z.write(s.toByteArray());z.closeEntry()}
            put("mimetype","application/epub+zip")
            put("META-INF/container.xml","""<?xml version="1.0"?><container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="c.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            put("c.opf","""<?xml version="1.0"?><package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="i"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:identifier id="i">x</dc:identifier><dc:title>t</dc:title><dc:language>en</dc:language></metadata><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="a"/></spine></package>""")
            put("a.xhtml","""<?xml version="1.0"?><html xmlns="http://www.w3.org/1999/xhtml" xml:lang="en" lang="en"><head><title>t</title></head><body>$body</body></html>""")
        }
        val c=RuntimeEnvironment.getApplication();val h=DefaultHttpClient()
        val a=AssetRetriever(c.contentResolver,h).retrieve(f.toUrl(isDirectory=false)).getOrElse{error(it.toString())}
        PublicationOpener(EpubParser(h),emptyList()).open(a,allowUserInteraction=false).getOrElse{error(it.toString())}
    }
    private fun utterances(p:Publication,l:Locator)=runBlocking{
        val tk=TextContentTokenizer(language=Language("en"),overrideContentLanguage=false,textTokenizerFactory={NarrationPassageTokenizer(it)})
        val it=requireNotNull(p.content(l)).iterator();val r=mutableListOf<String>()
        while(true){val e=it.nextOrNull()?:break
            for(t in tk.tokenize(e))if(t is Content.TextElement)r+=t.segments.map{s->s.text}.filter{s->s.any{c->c.isLetterOrDigit()}}}
        r
    }
    private fun base(p:Publication)=requireNotNull(p.locatorFromLink(p.readingOrder[0]))

    @Test fun a_markupStartPoints(){
        val filler=(1..40).joinToString(""){"<p>Ordinary following paragraph number $it.</p>"}
        val cases=JSONArray(File("src/test/resources/review-cases.json").readText())
        for(i in 0 until cases.length()){val c=cases.getJSONObject(i)
            if(c.isNull("pt")){out("MARKUP ${c.getString("n")}: no point -> 'Could not locate the visible text'");continue}
            val q=c.getJSONObject("pt");val b=PageSpeechBoundary(0,q.getString("quote"),q.getString("before"),q.getString("after"),q.getString("selector"))
            val p=epub(c.getString("h")+filler);val u=utterances(p,b.locator(base(p)))
            val at=u.take(33).indexOfFirst{PageSpeechMatch.find(it,b)!=null}
            out("MARKUP ${c.getString("n")}: "+(if(at<0)"NOT FOUND in 33 utterances -> narration ERROR; first utterances=${u.take(3)}" else "ok utterance#$at offset ${PageSpeechMatch.find(u[at],b)}"))
        }
    }
    @Test fun b_duplicatePhraseAcrossUtterances(){
        val s=listOf("He said nothing more that evening.","The lamp burned low.","Rain fell on the roof.","A dog barked twice.","The clock struck ten.","She closed the book.",
            "Morning came slowly.","The road was empty.","He said nothing more that evening.","Then the letter arrived.")
        val text=s.joinToString(" ");val p=epub("<p>$text</p>")
        val at=text.lastIndexOf("He said");val b=PageSpeechBoundary(0,"He said nothing more",text.substring(at-55,at),text.substring(at+20,minOf(text.length,at+75)),"body > p:nth-of-type(1)")
        val u=utterances(p,b.locator(base(p)));out("DUP utterances=${u.size}")
        val i=u.indexOfFirst{PageSpeechMatch.find(it,b)!=null};val o=PageSpeechMatch.find(u[i],b)!!
        out("DUP visible target is the SECOND occurrence (followed by 'Then the letter'); engine starts at utterance#$i offset $o: '${u[i].substring(o).take(60)}'")
    }
    private inner class Head:LocalPcmOutput{
        var w=0L;var t0=0L;var live=false
        override fun fitShortClip(frames:Int){}
        override fun write(data:ShortArray,offset:Int,count:Int):Int{w+=count;return count}
        override fun play(){live=true;t0=SystemClock.elapsedRealtime()}
        override val playing get()=live
        override val head get()=minOf(w,(SystemClock.elapsedRealtime()-t0)*8)
        override fun pause(){live=false};override fun release(){live=false}
    }
    /** 8 kHz, 60 ms per character, one exact mark per word. */
    private fun clip(t:String)=SupertonicNarrator.Clip(ShortArray(t.length*480){1000},8000,Regex("[\\p{L}\\p{N}]+").findAll(t).map{SpeechAlignment.Mark(it.range.first,it.range.last+1,it.range.first*480+1)}.toList())
    private fun pump(ms:Long){val n=ms/20;for(i in 0 until n){shadowOf(Looper.getMainLooper()).idleFor(20,TimeUnit.MILLISECONDS);if(i%5==0L)Thread.sleep(1)}}
    private fun <T> onMain(f:suspend()->T):T{val d=CoroutineScope(Dispatchers.Main).async{f()};val end=System.currentTimeMillis()+20000
        while(!d.isCompleted&&System.currentTimeMillis()<end){shadowOf(Looper.getMainLooper()).idle();Thread.sleep(2)};return d.getCompleted()}

    @Test fun c_pauseThenPlayThroughRealReadiumNavigator(){
        val s=listOf("The harbour was quiet when the first boats came home.","Nobody on the wall spoke or waved to them.","Anna counted the lanterns one by one until the last.","There should have been nine but she saw only eight.",
            "Her brother stood beside her and said the number aloud.","Then the ninth light rose slowly behind the breakwater.")
        val text=s.joinToString(" ");val p=epub("<p>$text</p><p>After.</p>");val at=text.indexOf("Her brother")
        val b=PageSpeechBoundary(0,"Her brother stood beside",text.substring(at-55,at),text.substring(at+24,at+70),"body > p:nth-of-type(1)")
        val synth=Collections.synchronizedList(mutableListOf<String>());val real=LocalNeuralProvider(RuntimeEnvironment.getApplication(),{true})
        val prov=object:TtsEngineProvider<LocalSettings,LocalPreferences,LocalEditor,LocalError,LocalVoice> by real{
            override suspend fun createEngine(publication:Publication,initialPreferences:LocalPreferences):Try<TtsEngine<LocalSettings,LocalPreferences,LocalError,LocalVoice>,Error> =
                Try.success(LocalNeuralEngine(RuntimeEnvironment.getApplication(),initialPreferences,{true},{},LocalClipSynthesis{t,_,_,_,_,_->synth.add(t);clip(t)},LocalPcmOutputFactory{Head()},contextualSpeech=true,initialPage=b,initialBoundaries=listOf(b)))}
        val f=requireNotNull(TtsNavigatorFactory(RuntimeEnvironment.getApplication(),p,prov,{NarrationPassageTokenizer(it)}))
        val nav=onMain{f.createNavigator(object:TtsNavigator.Listener{override fun onStopRequested(){}},b.locator(base(p)),LocalPreferences(Language("en"))).getOrElse{error(it.message)}}
        val seen=mutableListOf<String>();val job=CoroutineScope(Dispatchers.Main).launch{nav.location.collect{l->if(l.range!=null)seen+=l.range!!.first.toString()+":'"+l.tokenLocator?.text?.highlight.orEmpty().take(42)+"'"}}
        nav.play();pump(4500);out("RESUME page starts at char $at; before pause heard ranges $seen")
        nav.pause();pump(600);seen.clear();nav.play();pump(1500)
        out("RESUME after Pause -> Play first heard ranges ${seen.take(2)}");out("RESUME synthesised: ${synth.map{it.take(34)}}")
        job.cancel();nav.close();pump(200)
    }
    @Test fun d_boundaryWordWithoutMark(){
        val t="When she came home the lamps were lit. Every street in the old town led down to the river, and every shop seemed to belong to another century."
        val at=t.indexOf("Every street");val b=PageSpeechBoundary(1,"Every street in the","were lit. "," old town led down","body > p");val seg=SpeechSegments.Segment(0,t.length);val all=clip(t).marks
        fun ev(m:List<SpeechAlignment.Mark>)=AlignedSpeechRanges.events(t,seg,m,listOf(b))
        out("TURN all marks: events that can turn the page="+ev(all).count{it.page==1})
        val one=ev(all.filter{it.start!=at});out("TURN only the word 'Every' unmarked: events that can turn the page="+one.count{it.page==1}+", events matching boundary at 0="+one.count{PageSpeechMatch.find(t.substring(it.start,it.end),b)==0}+" of "+one.size)
        out("TURN no marks: events="+ev(emptyList()).size)
    }
    @Test fun e_shortSuffixFirstClip(){
        val t="The harbour was quiet when the first boats came home. Nobody on the wall spoke or waved to them. Anna counted the lanterns one by one until the last. There should have been nine but she saw only eight of them. Her brother stood beside her and said the number aloud to nobody. Then the ninth light rose slowly behind the breakwater."
        val c=SpeechSegments.contextual(t,"en",300);val end=c[0].end();val at=t.lastIndexOf("aloud",end)
        out("SUFFIX chunks=${c.map{it.end()-it.start()}} chars; page starting at 'aloud' -> first clip is only '${t.substring(at,end)}', next clip is synthesised after it starts playing")
    }
    @Test fun f_sleepTimerOnPageTurn(){
        val c=Robolectric.buildService(NarrationService::class.java).create();val sv=c.get()
        val port=sv.onBind(Intent().setAction(NarrationService.ACTION_BIND)) as NarrationService.Port
        val a=requireNotNull(Locator.fromJSON(JSONObject().put("href","one.xhtml").put("type","application/xhtml+xml")));val id="a".repeat(64)
        @Suppress("UNCHECKED_CAST") val st=NarrationService::class.java.getDeclaredField("mutable").apply{isAccessible=true}.get(sv) as MutableStateFlow<NarrationService.ViewState>
        st.value=NarrationService.ViewState(NarrationService.Phase.PLAYING,bookId=id,anchor=a,audible=a);port.setSleepTimer(15)
        out("SLEEP deadline armed="+(port.state.value.sleepDeadline!=null))
        port.restartAtPage(id,a,PageSpeechBoundary(1,"x y z","","","body"),emptyList(),true)
        out("SLEEP after one page swipe while playing: deadline="+port.state.value.sleepDeadline+" phase="+port.state.value.phase);runCatching{c.destroy()}
    }
}
