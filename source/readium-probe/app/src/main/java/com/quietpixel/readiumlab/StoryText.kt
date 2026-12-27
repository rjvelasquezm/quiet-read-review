package com.quietpixel.readiumlab

import java.text.BreakIterator
import java.util.Locale

/** A point in the book's own text: reading-order section, paragraph, UTF-16 offset.
 * Paragraphs are those of [SourceResolver.paragraphs]. */
internal data class Place(val spine:Int,val para:Int,val offset:Int):Comparable<Place>{
    override fun compareTo(other:Place)=compareValuesBy(this,other,Place::spine,Place::para,Place::offset)
}

/** Plain-text questions about a chapter: where am I, what did I just read, what comes next,
 * and where is a natural place to stop. No Android, no AI, nothing generated. */
internal object StoryText{
    private val space=Regex("[\\s\\u00A0\\u2007\\u202F]+")
    private fun norm(s:String)=s.replace(space," ")
    private val titles=Regex("(?:^|[\\s(“\"'‘¿¡—-])(?:Mr|Mrs|Ms|Dr|St|Prof|Rev|Capt|Col|Gen|Lt|Sgt|Hon|Sr|Sra|Srta|Dra|Ud|Uds|Vd|Vds|D|No|Vol|[A-Z])\\.$")

    /** A saved place needs a phrase, not a word: "the" can occur hundreds of times in a chapter and
     * the exact-text check used when restoring a backup rightly refuses that. */
    fun phrase(word:String,after:String,min:Int=48):Pair<String,String>{
        if(word.length>=min)return word to after
        val cut=after.indexOf(' ',min-word.length).let{if(it<0)after.length else it}
        val text=word+after.substring(0,cut);val kept=text.trimEnd()
        return kept to text.substring(kept.length)+after.substring(cut)
    }
    fun readable(p:String)=p.any{it.isLetterOrDigit()}
    /** A short line without closing punctuation. Used only to skip titles, never to drop prose. */
    fun heading(p:String):Boolean{
        val t=p.trim()
        if(t.length>=80||!readable(t))return false
        return firm(t)||t.last().let{it.isLetterOrDigit()||it==')'}
    }
    private val numbered=Regex("(?i)(chapter|cap[ií]tulo|part|parte|book|libro)\\b.{0,20}")
    private fun firm(t:String)=t.uppercase()==t&&t.any{it.isLetter()}&&t.length<60||numbered.matches(t)
    /** Verse also has short lines without a full stop, but it comes in runs. */
    private fun headingAt(paras:List<String>,i:Int):Boolean{
        fun verse(j:Int)=paras.getOrNull(j)?.let{heading(it)&&!firm(it.trim())}==true
        return heading(paras[i])&&(firm(paras[i].trim())||!verse(i-1)&&!verse(i+1))
    }
    fun sceneBreak(p:String)=!readable(p)

    /** Find a viewport or audio quote in the chapter. Repeats are settled by the text around the
     * quote, then by reading progression. Undecided means null: never guess a place. */
    fun locate(spine:Int,paras:List<String>,quote:String?,before:String?,after:String?,progression:Double?=null):Place?{
        val q=norm(quote.orEmpty()).trim().take(120).trimEnd().takeIf{readable(it)}?:return null
        val b=norm(before.orEmpty()).trimStart().takeLast(60);val a=norm(after.orEmpty()).take(60)
        class Hit(val place:Place,val score:Int)
        val hits=ArrayList<Hit>()
        for((i,p) in paras.withIndex()){
            var from=p.indexOf(q)
            while(from>=0){
                val left=p.substring(maxOf(0,from-60),from);val right=p.substring(from+q.length,minOf(p.length,from+q.length+60))
                hits+=Hit(Place(spine,i,from),left.commonSuffixWith(b).length+right.commonPrefixWith(a).length)
                if(hits.size>400)return null
                from=p.indexOf(q,from+1)
            }
        }
        if(hits.isEmpty())return null
        val best=hits.maxOf{it.score};val top=hits.filter{it.score==best}
        if(top.size==1)return top.single().place
        val at=progression?.takeIf{it.isFinite()&&it in 0.0..1.0}?:return null
        val total=paras.sumOf{it.length+1}.coerceAtLeast(1)
        val starts=paras.runningFold(0){n,p->n+p.length+1}
        return top.minBy{kotlin.math.abs((starts[it.place.para]+it.place.offset).toDouble()/total-at)}.place
    }

    fun sentences(p:String,locale:Locale=Locale.ENGLISH):List<IntRange>{
        val it=BreakIterator.getSentenceInstance(locale);it.setText(p)
        val out=ArrayList<IntRange>();var start=it.first();var end=it.next()
        while(end!=BreakIterator.DONE){
            val previous=out.lastOrNull()
            if(previous!=null&&titles.containsMatchIn(p.substring(previous.first,previous.last+1).trimEnd()))out[out.lastIndex]=previous.first until end
            else out+=start until end
            start=end;end=it.next()
        }
        return out
    }

    /** The author's last lines before this place, ending exactly there. Only earlier text is touched. */
    fun lastLines(paras:List<String>,at:Place,min:Int=120,max:Int=320,locale:Locale=Locale.ENGLISH):String?{
        if(at.para !in paras.indices||at.offset !in 0..paras[at.para].length)return null
        val parts=ArrayDeque<String>();var size=0
        var i=at.para;var end=at.offset
        while(i>=0&&size<min){
            val p=paras[i]
            if(end>0&&readable(p.substring(0,end))&&!headingAt(paras,i)){
                var chosen=""
                for(s in sentences(p.substring(0,end),locale).asReversed()){
                    val candidate=p.substring(s.first,end).trim()
                    if(chosen.isNotEmpty()&&size+candidate.length>max)break
                    chosen=candidate
                    if(size+chosen.length>=min)break
                }
                if(size>0&&size+chosen.length>max)break
                if(chosen.length>max){
                    val cut=chosen.length-max;val word=chosen.indexOf(' ',cut)
                    chosen="…"+chosen.substring(if(word in 0 until chosen.length-1)word+1 else cut)
                }
                if(chosen.isNotEmpty()){parts.addFirst(chosen);size+=chosen.length}
            }else if(parts.isNotEmpty()&&(headingAt(paras,i)||sceneBreak(p)))break
            i--;if(i>=0)end=paras[i].length
        }
        return parts.joinToString("\n").takeIf{it.length>=12}
    }

    /** What you will read next, from the start of the current sentence. For the home screen only. */
    fun nextLines(paras:List<String>,at:Place,min:Int=90,max:Int=220,locale:Locale=Locale.ENGLISH):String?{
        if(at.para !in paras.indices)return null
        val out=StringBuilder();var i=at.para;var from=at.offset
        while(i<paras.size&&out.length<min){
            val p=paras[i]
            if(readable(p)&&!headingAt(paras,i))for(s in sentences(p,locale)){
                if(s.last<from)continue
                val t=p.substring(s.first,s.last+1).trim()
                if(t.isEmpty())continue
                if(out.isNotEmpty()&&out.length+t.length+1>max)return out.toString()
                if(out.isNotEmpty())out.append(' ')
                out.append(t);if(out.length>=min)break
            }
            i++;from=0
        }
        val text=out.toString()
        if(text.length<=max)return text.takeIf{readable(it)}
        return text.take(max).substringBeforeLast(' ').trimEnd(',',';',':',' ')+"…"
    }

    enum class Pause{PARAGRAPH,SCENE,CHAPTER}
    data class Stretch(val stop:Place,val chars:Int,val kind:Pause)
    private fun spoken(p:String)=p.trimStart().firstOrNull()?.let{it in "“\"‘'—–-«"}==true
    /** The best nearby place to stop: chapter end, then scene break, then a quiet paragraph end. */
    fun stretch(paras:List<String>,from:Place,target:Int):Stretch?{
        if(from.para !in paras.indices||target<200)return null
        var chars=-from.offset;var best:Stretch?=null;var bestCost=Double.MAX_VALUE
        val last=paras.indices.lastOrNull{readable(paras[it])}?:return null
        for(i in from.para..last){
            chars+=paras[i].length+1
            if(!readable(paras[i])||headingAt(paras,i)&&i<last)continue
            val next=paras.getOrNull(i+1)
            val kind=when{i==last->Pause.CHAPTER;next!=null&&(sceneBreak(next)||headingAt(paras,i+1))->Pause.SCENE;else->Pause.PARAGRAPH}
            val ratio=chars.toDouble()/target
            if(ratio>=0.5||i==last){
                val cost=kotlin.math.abs(ratio-1)-when(kind){Pause.CHAPTER->0.5;Pause.SCENE->0.4;Pause.PARAGRAPH->0.0}+
                    (if(kind==Pause.PARAGRAPH&&(spoken(paras[i])||next?.let(::spoken)==true))0.15 else 0.0)
                if(cost<bestCost){bestCost=cost;best=Stretch(Place(from.spine,i,paras[i].length),chars,kind)}
            }
            if(ratio>1.7)break
        }
        return best?.takeIf{it.chars>0}
    }

    /** Characters from a to b in one section, or across one section boundary. Null if not forward/adjacent. */
    fun distance(a:Place,aParas:List<String>,b:Place,bParas:List<String>):Int?{
        fun flat(p:Place,ps:List<String>)=(0 until minOf(p.para,ps.size)).sumOf{ps[it].length+1}+p.offset
        if(b<a)return null
        if(a.spine==b.spine)return flat(b,bParas)-flat(a,aParas)
        if(b.spine!=a.spine+1)return null
        return aParas.sumOf{it.length+1}-flat(a,aParas)+flat(b,bParas)
    }
    fun slice(paras:List<String>,from:Place,to:Place):String{
        if(from.spine!=to.spine||to<=from)return ""
        return (from.para..minOf(to.para,paras.lastIndex)).joinToString("\n"){i->
            val p=paras[i];p.substring(if(i==from.para)from.offset.coerceAtMost(p.length) else 0,if(i==to.para)to.offset.coerceIn(0,p.length).coerceAtLeast(if(i==from.para)from.offset.coerceAtMost(p.length) else 0) else p.length)
        }.trim()
    }

    data class Mention(val place:Place,val text:String)
    /** Whole-word mentions of a name strictly before [until]. */
    fun mentions(spine:Int,paras:List<String>,name:String,until:Place?,limit:Int,latest:Boolean,locale:Locale=Locale.ENGLISH):List<Mention>{
        val n=norm(name).trim().trim('.',',',';',':','!','?','“','”','"','«','»','(',')').removeSuffix("’s").removeSuffix("'s")
        if(n.length !in 2..60||!readable(n))return emptyList()
        val word=Regex("(?<![\\p{L}\\p{N}])"+Regex.escape(n)+"(?![\\p{L}\\p{N}])")
        val out=ArrayList<Mention>()
        val order=if(latest)paras.indices.reversed() else paras.indices
        for(i in order){
            val p=paras[i];if(until!=null&&Place(spine,i,0)>=until||heading(p))continue
            val s=sentences(p,locale).let{if(latest)it.asReversed() else it}
            for(r in s){
                if(until!=null&&Place(spine,i,r.last+1)>until)continue
                val t=p.substring(r.first,r.last+1).trim()
                if(word.containsMatchIn(t))out+=Mention(Place(spine,i,r.first),if(t.length<=300)t else t.take(300).substringBeforeLast(' ')+"…")
                if(out.size>=limit)return out
            }
        }
        return out
    }
}

/** What has actually been read, as stretches of book text, plus the reader's own pace.
 * A jump, a skim or a move backwards never counts as reading the text in between. */
internal class ReadingTrail(ranges:List<Pair<Place,Place>> = emptyList(),pace:Double=DEFAULT_PACE){
    var ranges=ranges;private set
    /** Characters per second. */
    var pace=pace.takeIf{it.isFinite()}?.coerceIn(6.0,60.0)?:DEFAULT_PACE;private set
    private var last:Place?=null;private var lastAt=0L
    companion object{
        const val DEFAULT_PACE=20.0
        const val PAGE=4000            // more than two dense phone pages
        private const val SKIM=100.0   // characters per second
        private const val SPEECH=30.0  // fastest narration, characters per second
        private const val MAX=64
    }
    /** [chars] is the forward distance from the previous place, or null when it is not adjacent. */
    fun moved(to:Place,at:Long,chars:Int?,listening:Boolean=false):Boolean{
        val from=last;val seconds=(at-lastAt)/1000.0
        last=to;lastAt=at
        if(from==null||chars==null||chars<=0||seconds<=0)return false
        val allowed=if(listening)maxOf(PAGE.toDouble(),seconds*SPEECH) else PAGE.toDouble()
        if(chars>allowed||!listening&&chars/seconds>SKIM)return false
        if(!listening&&chars in 200..PAGE&&seconds in 4.0..240.0)pace+=((chars/seconds).coerceIn(6.0,60.0)-pace)*0.15
        add(from,to);return true
    }
    fun previous()=last
    /** Context already behind a saved place when a book is first seen by this feature. */
    fun seed(from:Place,to:Place){if(ranges.isEmpty()&&from<to)add(from,to)}
    private fun add(from:Place,to:Place){
        val all=(ranges+(from to to)).sortedBy{it.first}
        val merged=ArrayList<Pair<Place,Place>>()
        for(r in all){
            val l=merged.lastOrNull()
            if(l!=null&&r.first<=l.second)merged[merged.lastIndex]=l.first to maxOf(l.second,r.second)
            else merged+=r
        }
        // Drop the earliest stretches first; the recent ones are what a return needs.
        ranges=merged.takeLast(MAX)
    }
    /** The read stretch that ends at or contains [at]. */
    fun around(at:Place)=ranges.lastOrNull{it.first<=at&&it.second>=at}
    fun minutes(chars:Int)=maxOf(1,Math.round(chars/pace/60.0).toInt())
}
