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
    private val started=SystemClock.elapsedRealtime()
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
    private suspend fun click(desc:String,contains:Boolean=false){
        val deadline=SystemClock.elapsedRealtime()+25_000
        while(SystemClock.elapsedRealtime()<deadline){
            val v=find(window.decorView,desc,contains)
            if(v!=null){
                if(v.performClick())return
                val list=v.parent as? ListView
                if(list!=null){
                    val position=list.getPositionForView(v)
                    if(position>=0&&list.performItemClick(v,position,list.adapter.getItemId(position)))return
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
    private data class Progress(val ranges:Int,val pages:Int,val longestGap:Long)
    private suspend fun observe(ms:Long,label:String):Progress{
        val ranges=linkedSetOf<Locator>();val pages=linkedSetOf<Pair<String,Double?>>()
        var last:Locator?=null;var lastChange=0L;var longest=0L
        val until=SystemClock.elapsedRealtime()+ms
        while(SystemClock.elapsedRealtime()<until){
            val s=snap()
            check(s.phase!=NarrationService.Phase.ERROR){"Narration error "+s.detail}
            check(s.phase!=NarrationService.Phase.ENDED){"Premature end"}
            val now=SystemClock.elapsedRealtime()
            s.audible?.let{
                ranges.add(it)
                if(it!=last){if(lastChange!=0L)longest=maxOf(longest,now-lastChange);lastChange=now;last=it}
            }
            s.visible?.let{pages.add(it.href.toString().substringBefore('#') to it.locations.progression)}
            delay(250)
        }
        if(lastChange!=0L)longest=maxOf(longest,SystemClock.elapsedRealtime()-lastChange)
        log("$label ranges=${ranges.size}, rendered pages=${pages.size}, longest cursor gap ms=$longest")
        report.put(label,JSONObject().put("ranges",ranges.size).put("renderedPages",pages.size).put("longestCursorGapMs",longest))
        return Progress(ranges.size,pages.size,longest)
    }

    private fun page()=field("renderedPage") as? ManualReadAlongTurn.Page
    @Suppress("UNCHECKED_CAST")
    private fun points()=field("pageSpeechPoints") as List<PageSpeechBoundary>
    private suspend fun swipe(forward:Boolean){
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
    /** Match the complaint, not an isolated engine invariant: navigate silently
     * to a noninitial rendered page, then tap the real Listen entry point. The
     * first actual audible range is compared with an independently read DOM. */
    private suspend fun verifyStartFromSelectedPage(){
        val origin=page()?:error("No real initial page")
        swipe(true)
        val until=SystemClock.elapsedRealtime()+12_000
        var selected:ManualReadAlongTurn.Page?=null
        var expected:PageSpeechBoundary?=null
        while(SystemClock.elapsedRealtime()<until){
            val now=page()
            if(now!=null&&now.href==origin.href&&now.index!=origin.index){
                val first=actualVisibleBoundary(now.index);delay(100)
                val second=actualVisibleBoundary(now.index)
                if(first!=null&&first==second&&page()==now){selected=now;expected=second;break}
            }
            delay(50)
        }
        val target=selected?:error("Silent swipe did not go to a real page")
        val quote=expected?:error("Could not independently measure selected viewport")
        val reading=field("readingContent") as View
        val root=field("root") as View
        val safe=root.height-root.paddingTop-root.paddingBottom
        val before=reading.height
        check(safe>0&&before>=safe*.90){"Reader fills only ${before*100/safe}% of safe screen"}
        val start=SystemClock.elapsedRealtime()
        click("Listen to book")
        val first=await("first actually audible range",30_000){it.phase==NarrationService.Phase.PLAYING&&it.audible!=null}
        val elapsed=SystemClock.elapsedRealtime()-start
        report.put("initialListen",JSONObject().put("startMs",elapsed).put("page",target.index)
            .put("viewportPercent",before*100/safe).put("expected",quote.quote)
            .put("actual",first.audible?.text?.highlight.orEmpty()))
        check(first.audible?.href?.toString()?.substringBefore('#')==target.href&&atPoint(first,quote)){
            "Listen starts elsewhere; expected actual viewport "+quote.quote+" actual "+first.audible?.text?.highlight
        }
        check(page()==target){"Listen visibly moved away from selected page"}
        check(reading.height==before){"Listen changed reader height from $before to ${reading.height}"}
        check(elapsed<=3000){"Initial audible start too slow: ${elapsed}ms"}
        log("PASS start from selected visible page in ${elapsed}ms, stable compact viewport")
    }
    private suspend fun verifyAutoPage(){
        val p=currentWithPoints();val target=points().first{it.page==p.index+1}
        val initialActual=firstVisibleWord()
        log("AUTO target synthetic quote="+target.quote+" before="+target.before+" after="+target.after+" visible current="+initialActual)
        check(initialActual==points().first{it.page==p.index}.quote.split(Regex("\\s+")).first()){"Initial map disagrees with visible viewport"}
        val until=SystemClock.elapsedRealtime()+120_000L
        var sourceTime=0L;var pageTime=0L
        while(SystemClock.elapsedRealtime()<until){
            val now=SystemClock.elapsedRealtime();val s=snap()
            check(s.phase!=NarrationService.Phase.ERROR){"Narration error: "+s.detail}
            if(sourceTime==0L&&atPoint(s,target))sourceTime=now
            if(pageTime==0L&&page()?.index==target.page&&page()?.href==p.href){pageTime=now;log("AUTO rendered page quote="+points().firstOrNull{it.page==target.page}?.quote+" audible="+s.audible?.text?.highlight?.take(80))}
            if(sourceTime>0&&pageTime>0){
                val delta=pageTime-sourceTime
                report.put("autoPage",JSONObject().put("page",target.page).put("pageFromAudibleMs",delta))
                check(kotlin.math.abs(delta)<=750){"Page turn not synchronized; delta="+delta}
                delay(150)
                val actual=firstVisibleWord()
                report.put("autoPageVisibleWord",actual)
                check(actual==target.quote.split(Regex("\\s+")).first()){"Predicted page word differs from visible viewport: predicted="+target.quote+" actual="+actual}
                log("PASS aligned automatic page turn delay "+delta+"ms")
                return
            }
            if(pageTime>0&&sourceTime==0L&&now-pageTime>3000)error("Page turned without matching audible source words; target="+target.quote.take(70)+" actual="+s.audible?.text?.highlight?.take(70))
            delay(40)
        }
        error("Exact next-page audible range did not advance the rendered page")
    }
    private suspend fun verifySwipe(forward:Boolean,playing:Boolean){
        val origin=currentWithPoints()
        val started=SystemClock.elapsedRealtime()
        swipe(forward)
        val until=SystemClock.elapsedRealtime()+40_000
        var target:ManualReadAlongTurn.Page?=null
        var exact:PageSpeechBoundary?=null
        while(SystemClock.elapsedRealtime()<until){
            val s=snap();check(s.phase!=NarrationService.Phase.ERROR){"Swipe caused narration error "+s.detail}
            val pg=page()
            if(pg!=null&&pg!=origin&&pg.href==origin.href){
                if(target==null)target=pg
                if(pg!=target)error("Old narration moved the selected page again")
                if(exact==null){
                    val first=actualVisibleBoundary(pg.index)
                    delay(80)
                    val second=actualVisibleBoundary(pg.index)
                    if(first!=null&&first==second&&page()==pg){
                        exact=second;log("SWIPE independently visible target="+second!!.quote+" playing="+playing)
                    }
                }
                if(exact!=null){
                    if(playing&&s.phase==NarrationService.Phase.PLAYING&&atPoint(s,exact)){
                        val elapsed=SystemClock.elapsedRealtime()-started
                        report.put("activeSwipe",JSONObject().put("page",pg.index).put("resumeMs",elapsed))
                        check(firstVisibleWord()==exact.quote.split(Regex("\\s+")).first()){"Active swipe moved away from selected viewport"}
                        check(elapsed<=8000){"Active manual seek too slow: ${elapsed}ms"}
                        log("PASS playing swipe resumes exact visible first words");return
                    }
                    if(!playing&&s.phase==NarrationService.Phase.PAUSED&&s.audible==null){
                        delay(600)
                        check(page()==pg&&snap().audible==null&&snap().phase==NarrationService.Phase.PAUSED){"Paused swipe restarted sound"}
                        click("Play or pause narration")
                        await("paused swipe Play resumes exact first words",30_000){it.phase==NarrationService.Phase.PLAYING&&atPoint(it,exact!!)}
                        check(page()==pg){"Resume returned to prior page"}
                        check(firstVisibleWord()==exact.quote.split(Regex("\\s+")).first()){"Paused swipe moved away from selected viewport"}
                        report.put("pausedSwipe",JSONObject().put("page",pg.index).put("resumeExact",true))
                        return
                    }
                }
            }
            delay(40)
        }
        error("Manual swipe did not resume at exact rendered page: target="+target+" exact="+(exact!=null))
    }
    private suspend fun saveReport(){
        report.put("elapsedMs",SystemClock.elapsedRealtime()-started)
        val uri=intent.data
        if(uri!=null&&uri.scheme=="content")withContext(Dispatchers.IO){
            runCatching{contentResolver.openOutputStream(uri,"w")?.use{it.write(report.toString(2).toByteArray())}}.onFailure{Log.w("QuietAcceptance","Could not write provided result file",it)}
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
                val errors=mutableListOf<String>()
                suspend fun stage(label:String,run:suspend()->Unit){
                    try{run()}catch(c:CancellationException){throw c}catch(e:Exception){
                        errors.add(label+": "+e.message);report.put(label+"Failure",e.message.orEmpty());log("FAIL "+label+" "+e.message)
                    }
                }
                stage("initialListen"){verifyStartFromSelectedPage()}
                if(snap().phase==NarrationService.Phase.PLAYING)stage("autoPage"){verifyAutoPage()}
                if(snap().phase==NarrationService.Phase.PLAYING)stage("activeSwipe"){verifySwipe(true,true)}
                if(snap().phase==NarrationService.Phase.PLAYING)click("Play or pause narration")
                if(snap().phase==NarrationService.Phase.PAUSED)stage("pausedSwipe"){verifySwipe(false,false)}
                check(errors.isEmpty()){errors.joinToString("; ")}
                report.put("passed",true)
                saveReport();finish()
            }catch(c:CancellationException){throw c}
            catch(e:Exception){
                report.put("passed",false).put("failure",e.message.orEmpty().take(250));saveReport()
                // Signal a real native test failure to Test Lab; never fake pass.
                throw AssertionError("Quiet Read native scenario failed: "+e.message,e)
            }
        }
    }
}
