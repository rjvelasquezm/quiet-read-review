package com.quietpixel.readiumlab

import kotlinx.coroutines.*
import java.util.Locale

/** The phone's language model, or a test double. */
internal fun interface StoryModel{
    sealed interface Reply{
        data class Text(val value:String):Reply
        /** Busy, over quota or not in the foreground. Try again no sooner than this. */
        data class Later(val millis:Long):Reply
        data object Failed:Reply
    }
    suspend fun ask(instruction:String,input:String,maxTokens:Int):Reply
}

/** Keeps "where was I?" answered before it is asked. Follows the reader through one book, notes what
 * was read, and prepares a short recap in small steps while the book is open, because the phone may
 * refuse model work in the background. Everything here is main-thread; chapter parsing is the caller's
 * suspend function. Without a model it still provides the author's last lines, pace and next pause. */
internal class StoryCompanion(
    val bookId:String,private val scope:CoroutineScope,private val language:String,
    private val sections:Int,private val chapter:suspend (Int)->List<String>,
    initial:StoryNotes,private val save:(StoryNotes)->Unit,
    private val model:()->StoryModel?,private val now:()->Long
){
    var state=initial;private set
    var place:Place?=null;private set
    private val locale=if(language=="es")Locale("es") else Locale.ENGLISH
    private var job:Job?=null
    private var notBefore=0L
    private var closed=false
    private val refused=HashSet<Pair<Place,Place>>()
    var onRecap:(()->Unit)?=null
    companion object{
        const val NOTE_MIN=4500;const val NOTE_MAX=7000;const val CHAPTER_TAIL=1200
        const val RECAP_STEP=1500;const val LATEST=2400;const val SEED=6000;const val NEAR=6000
    }

    suspend fun locate(spine:Int,quote:String?,before:String?,after:String?,progression:Double?):Place?{
        if(spine !in 0 until sections)return null
        return StoryText.locate(spine,chapter(spine),quote,before,after,progression)
    }
    /** The saved place when a book opens. Reading nothing, but a sensible start for a book already under way. */
    suspend fun opened(at:Place){
        val ps=chapter(at.spine);if(closed)return
        if(state.trail.ranges.isEmpty()){
            var chars=at.offset;var i=at.para
            while(i>0&&chars<SEED){i--;chars+=ps[i].length+1}
            state.trail.seed(Place(at.spine,i,0),at)
        }
        state.trail.moved(at,now(),null);place=at
    }
    suspend fun moved(at:Place,listening:Boolean=false){
        val from=state.trail.previous()
        val chars=if(from==null||from==at)null else StoryText.distance(from,chapter(from.spine),at,chapter(at.spine))
        if(closed)return
        if(from!=at){
            if(state.trail.moved(at,now(),chars,listening))save(state)
        }
        place=at
    }

    data class Pause(val stop:Place,val minutes:Int,val kind:StoryText.Pause)
    data class Return(val lastLines:String?,val recap:String?,val pause:Pause?)
    private suspend fun lastLines(at:Place):String?{
        StoryText.lastLines(chapter(at.spine),at,locale=locale)?.let{return it}
        // At the top of a chapter the thread is at the end of the previous one.
        for(s in at.spine-1 downTo maxOf(0,at.spine-2)){
            val ps=chapter(s);val i=ps.indices.lastOrNull{StoryText.readable(ps[it])&&!StoryText.heading(ps[it])}?:continue
            return StoryText.lastLines(ps,Place(s,i,ps[i].length),locale=locale)
        }
        return null
    }
    suspend fun pauseAfter(at:Place,minutes:Int=5):Pause?{
        val s=StoryText.stretch(chapter(at.spine),at,(state.trail.pace*60*minutes).toInt())?:return null
        return Pause(s.stop,state.trail.minutes(s.chars),s.kind)
    }
    /** A recap made close behind this place. One from long before would answer the wrong question. */
    suspend fun recapNear(at:Place)=state.recapFor(at)?.takeIf{r->distance(r.upTo,at)?.let{it<=NEAR}==true}
    suspend fun returning(at:Place)=Return(lastLines(at),recapNear(at)?.text,pauseAfter(at))
    suspend fun nextLines(at:Place):String?{
        StoryText.nextLines(chapter(at.spine),at,locale=locale)?.let{return it}
        return if(at.spine+1<sections)StoryText.nextLines(chapter(at.spine+1),Place(at.spine+1,0,0),locale=locale) else null
    }

    private suspend fun nextChunk(at:Place):StoryNotes.Note?{
        val read=state.trail.around(at)?:return null
        val done=state.notes.filter{it.to<=at&&it.to>=read.first}.maxOfOrNull{it.to}
        var from=maxOf(read.first,done?:read.first)
        // After a long stretch elsewhere, only the recent past matters for picking the book up.
        if(from.spine<at.spine-1)from=Place(at.spine-1,0,0)
        while(from.spine<=at.spine){
            val ps=chapter(from.spine);val whole=from.spine<at.spine
            val limit=if(whole)Place(from.spine,maxOf(0,ps.size-1),ps.lastOrNull()?.length?:0) else at
            var end=from;var chars=0
            for(i in from.para until ps.size){
                val stop=Place(from.spine,i,ps[i].length)
                if(stop>limit)break
                val size=ps[i].length+1-(if(i==from.para)from.offset else 0)
                if(chars>=NOTE_MIN&&chars+size>NOTE_MAX)break
                chars+=size;end=stop
                if(chars>=NOTE_MAX)break
            }
            if(end>from&&(chars>=NOTE_MIN||whole&&chars>=CHAPTER_TAIL)&&(from to end) !in refused)return StoryNotes.Note(from,end,"")
            if(!whole)return null
            from=Place(from.spine+1,0,0)
        }
        return null
    }
    /** One paragraph can be longer than the model's window; keep the part nearest the reader. */
    private fun bounded(s:String,max:Int)=if(s.length<=max)s else s.takeLast(max).substringAfter(' ')
    private suspend fun ask(instruction:String,input:String,tokens:Int):String?{
        val m=model()?:return null
        return when(val r=m.ask(instruction,input,tokens)){
            is StoryModel.Reply.Text->r.value
            is StoryModel.Reply.Later->{notBefore=now()+r.millis.coerceIn(1000,6*3600_000L);null}
            StoryModel.Reply.Failed->{notBefore=now()+60_000;null}
        }
    }
    private suspend fun step(at:Place):Boolean{
        nextChunk(at)?.let{c->
            val source=bounded(StoryText.slice(chapter(c.from.spine),c.from,c.to),NOTE_MAX+500)
            val raw=ask(StoryPrompts.note(language),source,StoryPrompts.NOTE_TOKENS)?:return false
            val text=StoryPrompts.accept(raw,source,language,380,2)
            if(text==null)refused+=c.from to c.to
            else{state=state.with(c.copy(text=text));save(state)}
            return true
        }
        val old=recapNear(at)
        val read=state.trail.around(at)?:return false
        if(old!=null){
            val since=distance(old.upTo,at)
            if(since!=null&&since<RECAP_STEP)return false
        }
        val start=if(read.first.spine==at.spine)read.first else Place(at.spine,0,0)
        val latest=bounded(StoryText.slice(chapter(at.spine),start,at),LATEST)
        val notes=state.notesBefore(at).filter{it.to.spine>=at.spine-2}.takeLast(3).map{it.text}
        if(latest.length<300&&notes.isEmpty()||(at to at) in refused)return false
        val input=StoryPrompts.recapInput(notes,latest)
        val raw=ask(StoryPrompts.recap(language),input,StoryPrompts.RECAP_TOKENS)?:return false
        val text=StoryPrompts.accept(raw,input,language,480)
        if(text==null){refused+=at to at;return false}
        state=state.with(StoryNotes.Recap(at,text));save(state);onRecap?.invoke()
        return false
    }
    /** Bring notes and recap up to date for the current place. Bounded, one request at a time. */
    fun prepare(){
        if(closed||job?.isActive==true||now()<notBefore||model()==null)return
        val at=place?:return
        job=scope.launch{
            try{var steps=0;while(isActive&&steps++<4&&now()>=notBefore&&step(at))yield()}
            catch(e:CancellationException){throw e}
            catch(_:Exception){notBefore=now()+60_000}
        }
    }
    fun has(spine:Int)=spine in 0 until sections
    suspend fun distance(a:Place,b:Place)=if(!has(a.spine)||!has(b.spine)||b.spine-a.spine !in 0..1)null else StoryText.distance(a,chapter(a.spine),b,chapter(b.spine))
    fun forget(){interrupt();state=StoryNotes(state.trail);refused.clear();save(state)}
    /** The reader's own request, or leaving the screen, always comes first. */
    fun interrupt(){job?.cancel();job=null}
    fun close(){closed=true;onRecap=null;interrupt()}

    data class Who(val first:StoryText.Mention?,val recent:List<StoryText.Mention>)
    /** Only text before [at] is searched. */
    suspend fun who(name:String,at:Place):Who{
        var first:StoryText.Mention?=null
        for(s in 0..at.spine){
            first=StoryText.mentions(s,chapter(s),name,at.takeIf{s==at.spine},1,false,locale).firstOrNull();if(first!=null)break
        }
        if(first==null)return Who(null,emptyList())
        val recent=ArrayList<StoryText.Mention>()
        for(s in at.spine downTo first.place.spine){
            recent+=StoryText.mentions(s,chapter(s),name,at.takeIf{s==at.spine},4-recent.size,true,locale)
            if(recent.size>=4)break
        }
        return Who(first,recent.filter{it.place!=first.place}.reversed())
    }
    suspend fun describe(name:String,who:Who):String?{
        interrupt()
        val source=(listOfNotNull(who.first)+who.recent).joinToString("\n"){it.text}
        if(source.length<60)return null
        return StoryPrompts.accept(ask(StoryPrompts.who(language,name),source,StoryPrompts.WHO_TOKENS),source+" "+name,language,260,1)
    }
}
