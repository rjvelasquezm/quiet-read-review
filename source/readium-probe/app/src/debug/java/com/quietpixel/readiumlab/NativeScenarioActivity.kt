package com.quietpixel.readiumlab

import android.os.Bundle
import android.os.SystemClock
import android.util.Log
import android.view.View
import android.view.MotionEvent
import android.graphics.Rect
import android.view.ViewGroup
import android.widget.ListView
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/**
 * Debug-only native test transport for the Google Test Loop intent. The app
 * is not a game; this uses the documented native scenario transport to run
 * the real reader, real local synthesis, and real Android playback without a
 * separate instrumentation launcher. Never included in stable or phone pilot.
 */
@OptIn(ExperimentalReadiumApi::class)
class NativeScenarioActivity: MainActivity() {
    private val report=JSONObject()
    private val pcm=DiagnosticPcmCapture()
    private var cursorJob:Job?=null
    private data class CursorSample(val atMs:Long,val track:Int?,val phase:NarrationService.Phase?,val audible:Locator?)
    private val cursorSamples=ArrayList<CursorSample>()
    private var cursorOverflow=false
    private fun observeCursorEvents(){
        val control=field("port") as? NarrationService.Port?:error("Narration service unavailable")
        cursorJob=lifecycleScope.launch(Dispatchers.Main.immediate){
            control.state.collect{state->
                // A locator is app metadata only. Associate it with the
                // independently observed real audio stream; never call it proof
                // of the spoken words. First event wins, no eventual-match search.
                val track=pcm.snapshot().lastOrNull{it.firstSignalMs!=null&&it.playing}?.id
                if(cursorSamples.size<2048)cursorSamples.add(CursorSample(SystemClock.elapsedRealtime(),track,state.phase,state.audible))
                else cursorOverflow=true
            }
        }
    }
    private val started=SystemClock.elapsedRealtime()
    private val startedWall=System.currentTimeMillis()
    private fun log(msg:String){Log.i("QuietAcceptance",msg)}
    private fun field(name:String):Any?=MainActivity::class.java.getDeclaredField(name).apply{isAccessible=true}.get(this)
    private data class Snap(val phase:NarrationService.Phase?,val audible:Locator?,val visible:Locator?,val mode:Int,val detail:String)
    private fun snap():Snap{
        val state=(field("port") as? NarrationService.Port)?.state?.value
        val nav=field("visual") as? EpubNavigatorFragment
        return Snap(state?.phase,state?.audible,nav?.currentLocator?.value,field("mode") as Int,state?.detail.orEmpty())
    }
    private fun find(v:View,description:String,contains:Boolean=false):View? {
        if(!v.isShown)return null
        val label=v.contentDescription?.toString()
        if(v.isEnabled&&(if(contains)label?.contains(description)==true else label==description))return v
        if(v is ViewGroup) for(i in 0 until v.childCount) find(v.getChildAt(i),description,contains)?.let{return it}
        return null
    }
    private suspend fun click(desc:String,contains:Boolean=false):Long{
        val deadline=SystemClock.elapsedRealtime()+25_000
        while(SystemClock.elapsedRealtime()<deadline){
            val v=find(window.decorView,desc,contains)
            if(v!=null){
                val clickedAt=SystemClock.elapsedRealtime()
                if(v.performClick())return clickedAt
                val list=v.parent as? ListView
                if(list!=null){
                    val position=list.getPositionForView(v)
                    if(position>=0&&list.performItemClick(v,position,list.adapter.getItemId(position)))return clickedAt
                }
            }
            delay(250)
        }
        error("Missing or inactive control: "+desc)
    }
    private suspend fun await(label:String,timeout:Long,condition:(Snap)->Boolean):Snap{
        val until=SystemClock.elapsedRealtime()+timeout
        while(SystemClock.elapsedRealtime()<until){
            val s=snap()
            check(s.phase!=NarrationService.Phase.ERROR){"Narration error while "+label+": "+s.detail}
            if(condition(s)){log("PASS "+label);return s}
            delay(250)
        }
        val s=snap();error("Timeout "+label+" phase="+s.phase+" detail="+s.detail)
    }
    private fun page()=field("renderedPage") as? ManualReadAlongTurn.Page
    @Suppress("UNCHECKED_CAST")
    private fun points()=field("pageSpeechPoints") as List<PageSpeechBoundary>
    private suspend fun swipe(forward:Boolean):Long{
        val v=field("reader") as View
        val r=Rect();check(v.getGlobalVisibleRect(r)&&r.width()>200&&r.height()>200)
        val x0=if(forward)r.left+r.width()*.84f else r.left+r.width()*.16f
        val x1=if(forward)r.left+r.width()*.16f else r.left+r.width()*.84f
        val y=r.top+r.height()*.52f;val down=SystemClock.uptimeMillis()
        fun event(type:Int,x:Float){
            val ev=MotionEvent.obtain(down,SystemClock.uptimeMillis(),type,x,y,0)
            try{dispatchTouchEvent(ev)}finally{ev.recycle()}
        }
        event(MotionEvent.ACTION_DOWN,x0)
        for(i in 1..14){delay(16);event(MotionEvent.ACTION_MOVE,x0+(x1-x0)*i/14)}
        event(MotionEvent.ACTION_UP,x1)
        return SystemClock.elapsedRealtime()
    }
    private suspend fun currentWithPoints():ManualReadAlongTurn.Page{
        val limit=SystemClock.elapsedRealtime()+20000
        while(SystemClock.elapsedRealtime()<limit){
            val p=page()
            if(p!=null&&points().any{it.page==p.index}&&points().any{it.page==p.index+1})return p
            delay(80)
        }
        error("Missing rendered current/next exact page geometry")
    }
    private fun atPoint(s:Snap,p:PageSpeechBoundary)=s.audible?.text?.highlight?.let{PageSpeechMatch.find(it,p)==0}==true
    // Independent oracle uses only the actually visible viewport, not the predicted
    // columns or cached points and not the production PageSpeechProbe.
    private suspend fun actualVisibleBoundary(page:Int):PageSpeechBoundary?{
        val nav=field("visual") as? EpubNavigatorFragment?:return null
        val js="""(()=>{const tw=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT),r=document.createRange();let n;
        while(n=tw.nextNode()){const txt=n.textContent||'',p=n.parentElement;if(!p||p.closest('script,style,noscript,svg,math,textarea'))continue;
        const words=[...txt.matchAll(/\S+/g)];
        for(let k=0;k<words.length;k++){const w=words[k];r.setStart(n,w.index);r.setEnd(n,w.index+w[0].length);
        if([...r.getClientRects()].some(a=>a.width>0&&a.height>0&&a.left>=-1&&a.right<=window.innerWidth+1&&a.top>=-1&&a.bottom<=window.innerHeight+1)){
        const last=words[Math.min(words.length-1,k+3)],end=last.index+last[0].length;
        return JSON.stringify({quote:txt.slice(w.index,end),before:txt.slice(Math.max(0,w.index-55),w.index),after:txt.slice(end,end+55)});}}}
        return null;})()"""
        val raw=ReaderAnchor.probe{nav.evaluateJavascript(js)}?:return null
        return runCatching{
            val token=org.json.JSONTokener(raw).nextValue()
            val o=if(token is String)JSONObject(token)else token as JSONObject
            PageSpeechBoundary(page,o.getString("quote"),o.getString("before"),o.getString("after"))
        }.getOrNull()
    }
    private suspend fun firstVisibleWord():String? = actualVisibleBoundary(page()?.index?:0)?.quote?.split(Regex("\\s+"))?.firstOrNull()
    private suspend fun firstFreshOutput(
        marker:DiagnosticPcmCapture.Mark,clickedAt:Long,expected:PageSpeechBoundary,href:String,
        budgetMs:Long,label:String
    ):DiagnosticPcmCapture.StreamEvidence{
        val end=SystemClock.elapsedRealtime()+40_000L
        while(SystemClock.elapsedRealtime()<end){
            val s=snap()
            check(s.phase!=NarrationService.Phase.ERROR){"Narration error while $label: "+s.detail}
            val stream=pcm.firstFreshSignal(marker)
            if(stream!=null){
                // Use the FIRST new output and FIRST metadata for that stream.
                // Searching for the first correct locator would hide stale speech.
                val first=cursorSamples.firstOrNull{it.atMs>=clickedAt&&it.track==stream.id&&it.phase==NarrationService.Phase.PLAYING&&it.audible!=null}
                if(first!=null){
                    val ms=(stream.firstSignalMs!!-clickedAt).coerceAtLeast(0L)
                    val locator=first.audible?:error("Missing first locator")
                    val actual=locator.text.highlight.orEmpty()
                    report.put(label,JSONObject().put("digitalStartMs",ms).put("track",stream.id)
                        .put("expected",expected.quote).put("firstLocatorMetadata",actual)
                        .put("firstLocatorObservedMs",first.atMs-clickedAt).put("actionElapsedRealtimeMs",clickedAt)
                        .put("firstSignalElapsedRealtimeMs",stream.firstSignalMs)
                        .put("firstNonzeroSample",stream.firstNonzeroFrame)
                        .put("headConfirmed",true).put("acousticVerified",false))
                    check(locator.href.toString().substringBefore('#')==href&&PageSpeechMatch.find(actual,expected)==0){
                        "$label first locator belongs elsewhere; expected "+expected.quote+" actual "+actual
                    }
                    check(stream.firstNonzeroFrame!=null&&stream.firstNonzeroFrame<stream.capturedHeadSamples){
                        "$label first digital signal not retained in bounded WAV evidence"
                    }
                    check(ms<=budgetMs){"$label digital playback start too slow: ${ms}ms (budget ${budgetMs}ms)"}
                    check(pcm.oldStreamsStopped(marker)){"$label old audio track still running when new PCM reached head"}
                    log("PASS $label first new digital PCM head in ${ms}ms; locator matches viewport (not acoustic proof)")
                    return stream
                }
            }
            delay(20)
        }
        error("$label no new nonzero PCM reached playback head with fresh locator metadata")
    }
    private suspend fun requireQuiet(label:String,quietForMs:Long=650L){
        await("$label paused phase",15_000){it.phase==NarrationService.Phase.PAUSED}
        val deadline=SystemClock.elapsedRealtime()+2000L
        while(!pcm.quiet()&&SystemClock.elapsedRealtime()<deadline)delay(20)
        check(pcm.quiet()){"$label audio output did not stop on pause"}
        val quietMark=pcm.mark()
        val stable=SystemClock.elapsedRealtime()+quietForMs
        while(SystemClock.elapsedRealtime()<stable){
            check(snap().phase==NarrationService.Phase.PAUSED&&pcm.quiet()&&!pcm.advancedAfter(quietMark)){
                "$label playback restarted or head advanced while paused"
            }
            delay(25)
        }
    }
    /** Match the complaint: silently move to a noninitial page, independently
     * measure the visible DOM, then press actual Listen. Screen viewport and
     * digital playback head are independent of the narrator's location flow.
     * Latency starts on the actual click, not a wait for an enabled control. */
    private suspend fun verifyStartFromSelectedPage(){
        val origin=page()?:error("No real initial page")
        swipe(true)
        val until=SystemClock.elapsedRealtime()+12_000
        var selected:ManualReadAlongTurn.Page?=null
        var expected:PageSpeechBoundary?=null
        while(SystemClock.elapsedRealtime()<until){
            val now=page()
            if(now!=null&&now.href==origin.href&&now.index==origin.index+1){
                val first=actualVisibleBoundary(now.index);delay(100)
                val second=actualVisibleBoundary(now.index)
                if(first!=null&&first==second&&page()==now){selected=now;expected=second;break}
            }
            delay(40)
        }
        val target=selected?:error("Silent swipe did not go to exactly next rendered page")
        val quote=expected?:error("Could not independently measure selected viewport")
        val reading=field("readingContent") as View
        val root=field("root") as View
        val safe=root.height-root.paddingTop-root.paddingBottom
        val before=reading.height
        check(safe>0&&before>=safe*.90){"Reader fills only ${before*100/safe}% of safe screen"}
        val marker=pcm.mark()
        val clicked=click("Listen to book")
        check(clicked-marker.atMs<=2000){"Listen control unavailable at the already visible page"}
        firstFreshOutput(marker,clicked,quote,target.href,3000,"initialListen")
        report.put("initialViewportPercent",before*100/safe)
        check(page()==target){"Listen visibly moved away from selected page"}
        check(reading.height==before){"Listen changed reader height from $before to ${reading.height}"}
    }
    private suspend fun verifyAutoPage(){
        val p=currentWithPoints();val target=points().first{it.page==p.index+1}
        val initialActual=firstVisibleWord()
        log("AUTO target synthetic quote="+target.quote+" before="+target.before+" after="+target.after+" visible current="+initialActual)
        check(initialActual==points().first{it.page==p.index}.quote.split(Regex("\\s+")).first()){"Initial map disagrees with visible viewport"}
        val audioMark=pcm.mark()
        val until=SystemClock.elapsedRealtime()+120_000L
        var sourceTime=0L;var pageTime=0L
        while(SystemClock.elapsedRealtime()<until){
            val now=SystemClock.elapsedRealtime();val s=snap()
            check(s.phase!=NarrationService.Phase.ERROR){"Narration error: "+s.detail}
            if(sourceTime==0L&&atPoint(s,target))sourceTime=now
            if(pageTime==0L&&page()?.index==target.page&&page()?.href==p.href){pageTime=now;log("AUTO rendered page quote="+points().firstOrNull{it.page==target.page}?.quote+" audible="+s.audible?.text?.highlight?.take(80))}
            if(sourceTime>0&&pageTime>0){
                val delta=pageTime-sourceTime
                report.put("autoPage",JSONObject().put("page",target.page).put("pageFromLocatorMetadataMs",delta).put("acousticVerified",false))
                check(kotlin.math.abs(delta)<=750){"Page turn not synchronized; delta="+delta}
                delay(150)
                val actual=firstVisibleWord()
                report.put("autoPageVisibleWord",actual)
                check(actual==target.quote.split(Regex("\\s+")).first()){"Predicted page word differs from visible viewport: predicted="+target.quote+" actual="+actual}
                check(pcm.advancedAfter(audioMark)){"Page turn has no independent digital output progress"}
                log("PASS page turn vs locator metadata delta "+delta+"ms; digital output moving (not transcribed speech)")
                return
            }
            if(pageTime>0&&sourceTime==0L&&now-pageTime>3000)error("Page turned without matching audible source words; target="+target.quote.take(70)+" actual="+s.audible?.text?.highlight?.take(70))
            delay(40)
        }
        error("Exact next-page audible range did not advance the rendered page")
    }
    private suspend fun verifySwipe(forward:Boolean,playing:Boolean){
        val origin=currentWithPoints()
        val marker=pcm.mark()
        val released=swipe(forward)
        val until=SystemClock.elapsedRealtime()+12_000
        var target:ManualReadAlongTurn.Page?=null
        var exact:PageSpeechBoundary?=null
        var committedAt=0L
        val expectedIndex=origin.index+if(forward)1 else -1
        while(SystemClock.elapsedRealtime()<until){
            val s=snap();check(s.phase!=NarrationService.Phase.ERROR){"Swipe caused narration error "+s.detail}
            val pg=page()
            if(pg!=null&&pg!=origin){
                check(pg.href==origin.href&&pg.index==expectedIndex){"Swipe landed on unexpected page "+pg}
                if(target==null){target=pg;committedAt=SystemClock.elapsedRealtime()}
                if(pg!=target)error("Old narration moved the selected page again")
                val first=actualVisibleBoundary(pg.index)
                delay(80)
                val second=actualVisibleBoundary(pg.index)
                if(first!=null&&first==second&&page()==pg){exact=second;break}
            }
            delay(25)
        }
        val pg=target?:error("Swipe did not reach intended page")
        val quote=exact?:error("Swipe target geometry not independently measurable")
        report.put(if(playing)"activeSwipeScreen" else "pausedSwipeScreen",JSONObject()
            .put("swipeUpElapsedRealtimeMs",released).put("pageObservedElapsedRealtimeMs",committedAt)
            .put("page",pg.index).put("independentViewportQuote",quote.quote))
        if(playing){
            // A committed target must silence the prior output owner. A later
            // correct location cannot excuse continued sound from the old track.
            val stopDeadline=committedAt+750
            while(!pcm.oldStreamsStopped(marker)&&SystemClock.elapsedRealtime()<stopDeadline)delay(20)
            check(pcm.oldStreamsStopped(marker)){"Prior output still running after selected page committed"}
            val old=pcm.snapshot().filter{it.id<=marker.lastId}
            check(old.none{(it.pausedMs?:it.releasedMs?:Long.MAX_VALUE)>stopDeadline}){
                "Old output was stopped too late after manual page commit"
            }
            firstFreshOutput(marker,released,quote,pg.href,8000,"activeSwipe")
        }else{
            await("paused swipe settles at selected cursor",15_000){it.phase==NarrationService.Phase.PAUSED&&it.audible==null}
            requireQuiet("paused swipe")
            check(!pcm.advancedAfter(marker)){"Paused swipe generated playback before Play"}
            check(page()==pg){"Paused swipe did not retain selected page"}
            val resumeMarker=pcm.mark()
            val clicked=click("Play or pause narration")
            firstFreshOutput(resumeMarker,clicked,quote,pg.href,8000,"pausedSwipe")
        }
        check(page()==pg){"Resume returned to prior page"}
        check(firstVisibleWord()==quote.quote.split(Regex("\\s+")).first()){"Resume moved away from selected viewport"}
    }
    /** Inject a genuine fast pause during preparing/starting. This may race
     * successfully past PREPARING on fast hardware, but must stop regardless.
     * A delayed new generation after Pause is always a failure. */
    private suspend fun verifyRapidCommands(){
        click("Play or pause narration")
        requireQuiet("pause before rapid resume")
        val start=pcm.mark()
        click("Play or pause narration")
        // Do not wait for PLAYING: specifically exercise cancellation while
        // synthesis, prewarm or audio-track initialization may be pending.
        click("Play or pause narration")
        requireQuiet("rapid resume/pause",1200)
        check(pcm.oldStreamsStopped(start)){"An old stream survived rapid pause/resume"}
        report.put("rapidPause",JSONObject().put("quietAfterRapidCommand",true).put("acousticVerified",false))
    }
    private suspend fun stopAndConfirmQuiet(){
        (field("port") as? NarrationService.Port)?.stop()
        val deadline=SystemClock.elapsedRealtime()+2000
        while(!pcm.quiet()&&SystemClock.elapsedRealtime()<deadline)delay(20)
        check(pcm.quiet()){"Audio track did not stop at diagnostic teardown"}
        val mark=pcm.mark()
        delay(650)
        check(pcm.quiet()&&!pcm.advancedAfter(mark)){"Audio resumed at teardown"}
    }
    private suspend fun saveReport(){
        report.put("elapsedMs",SystemClock.elapsedRealtime()-started)
            .put("scenarioStartElapsedRealtimeMs",started).put("scenarioStartWallClockMs",startedWall)
            .put("evidence","Digital PCM acknowledged by real Android AudioTrack playback head; not speaker/microphone verification")
            .put("acousticVerified",false).put("pcmTrace",pcm.summary())
            .put("pcmTraceComplete",pcm.completeTrace()).put("cursorTraceComplete",!cursorOverflow)
        val uri=intent.data
        if(uri!=null&&uri.scheme=="content")withContext(Dispatchers.IO){
            runCatching{
                // Keep WAV excerpts out of logcat; result URI is only the
                // platform-provided synthetic-test artifact. Explicitly mark
                // separate audio review as incomplete.
                val artifact=JSONObject(report.toString()).put("headConfirmedDigitalWav",pcm.digitalExcerpts())
                contentResolver.openOutputStream(uri,"w")?.use{it.write(artifact.toString().toByteArray())}
            }.onFailure{Log.w("QuietAcceptance","Could not write provided result file",it)}
        }
        log("RESULT "+report.toString())
    }
    override fun onCreate(savedInstanceState:Bundle?){
        super.onCreate(savedInstanceState)
        if(!BuildConfig.DEBUG||intent.action!="com.google.intent.action.TEST_LOOP"||intent.getIntExtra("scenario",1)!=1){
            finish();return
        }
        lifecycleScope.launch{
            try{
                check(android.os.Build.VERSION.SDK_INT==37&&android.os.Build.MODEL=="Pixel 11"){"Requires exact Pixel 11 Android 17"}
                report.put("name","Quiet Read contextual narration and exact swipe native scenario").put("model",android.os.Build.MODEL).put("api",android.os.Build.VERSION.SDK_INT)
                click("A Laboratory of Small Decisions",true)
                click("Open table of contents")
                click("The return")
                await("real chapter loaded",20_000){it.visible?.href?.toString()?.contains("next.xhtml")==true}
                // FixtureStore's real selected book ID must match the packaged
                // EPUB digest. Other or imported books never enter the tap.
                pcm.installForSyntheticFixture(this@NativeScenarioActivity,field("currentBookId") as? String)
                observeCursorEvents()
                val errors=mutableListOf<String>()
                suspend fun stage(label:String,run:suspend()->Unit){
                    try{run()}catch(c:CancellationException){throw c}catch(e:Exception){
                        errors.add(label+": "+e.message);report.put(label+"Failure",e.message.orEmpty());log("FAIL "+label+" "+e.message)
                    }
                }
                stage("initialListen"){verifyStartFromSelectedPage()}
                // Never silently skip a stage because a post-click PAUSED
                // observation raced the service's asynchronous phase update.
                stage("autoPage"){
                    await("ready for automatic turn",15_000){it.phase==NarrationService.Phase.PLAYING}
                    verifyAutoPage()
                }
                stage("activeSwipe"){
                    await("ready for active manual turn",15_000){it.phase==NarrationService.Phase.PLAYING}
                    verifySwipe(true,true)
                }
                stage("pausedSwipe"){
                    await("ready to pause for manual turn",15_000){it.phase==NarrationService.Phase.PLAYING}
                    click("Play or pause narration")
                    requireQuiet("before paused swipe")
                    verifySwipe(false,false)
                }
                stage("rapidCommands"){
                    await("ready for rapid commands",15_000){it.phase==NarrationService.Phase.PLAYING}
                    verifyRapidCommands()
                }
                stage("teardown"){stopAndConfirmQuiet()}
                check(errors.isEmpty()){errors.joinToString("; ")}
                check(pcm.completeTrace()&&!cursorOverflow){"Bounded diagnostic trace overflowed"}
                report.put("passed",true).put("releaseAcceptance",false)
                saveReport();finish()
            }catch(c:CancellationException){throw c}
            catch(e:Exception){
                report.put("passed",false).put("failure",e.message.orEmpty().take(250))
                runCatching{stopAndConfirmQuiet()}.onFailure{report.put("teardownFailure",it.message.orEmpty())}
                saveReport()
                // Signal a real native test failure to Test Lab; never fake pass.
                throw AssertionError("Quiet Read native scenario failed: "+e.message,e)
            }finally{
                cursorJob?.cancel()
                pcm.close()
            }
        }
    }
}
