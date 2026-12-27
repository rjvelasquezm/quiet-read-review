package com.quietpixel.readiumlab

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.getOrElse

/** The welcome-back card. It floats over the foot of the page, so the page itself never moves,
 * and it goes away with the first page turn. The book is always open and readable behind it. */
internal class ReturnCard(private val activity:FragmentActivity,private val readOn:()->Unit,private val listen:()->Unit,private val offer:()->Unit):FrameLayout(activity){
    private fun dp(v:Int)=Math.round(v*resources.displayMetrics.density)
    private val heading=text(13f);private val recap=text(17f);private val recapLabel=text(12f)
    private val lines=text(17f);private val pause=text(13f)
    private val offerLink=button("Add a short recap next time","Set up short recaps made on this phone"){offer()}
    private val on=button("Read on","Close this card and keep reading"){readOn()}
    private val audio=button("Listen","Close this card and listen from this page"){listen()}
    private val box=LinearLayout(activity).apply{orientation=LinearLayout.VERTICAL;setPadding(dp(20),dp(16),dp(12),0)}
    private val scroll=ScrollView(activity)
    private val sheet=object:LinearLayout(activity){
        override fun onMeasure(w:Int,h:Int){
            // Never cover the line you are returning to, even with very large text.
            val limit=(MeasureSpec.getSize(h)*0.62f).toInt()
            super.onMeasure(w,if(MeasureSpec.getMode(h)==MeasureSpec.UNSPECIFIED)h else MeasureSpec.makeMeasureSpec(limit,MeasureSpec.AT_MOST))
        }
    }
    private fun text(size:Float)=TextView(activity).apply{textSize=size;setPadding(0,0,dp(8),dp(8))}
    private fun button(label:String,description:String,action:()->Unit)=Button(activity).apply{
        text=label;contentDescription=description;isAllCaps=false;textSize=15f;minHeight=dp(48);minimumHeight=dp(48);stateListAnimator=null
        setPadding(0,0,dp(24),0);gravity=Gravity.START or Gravity.CENTER_VERTICAL;setOnClickListener{action()}
    }
    init{
        val serif=Typeface.create("serif",Typeface.NORMAL)
        recap.typeface=Typeface.create("sans-serif",Typeface.NORMAL)
        lines.typeface=Typeface.create(serif,Typeface.ITALIC);lines.setLineSpacing(dp(3).toFloat(),1f);recap.setLineSpacing(dp(2).toFloat(),1f)
        recapLabel.text="Recap made on this phone. It can be wrong."
        for(v in listOf(heading,recap,recapLabel,lines,pause))box.addView(v,LinearLayout.LayoutParams(-1,-2))
        box.addView(offerLink,LinearLayout.LayoutParams(-2,-2))
        // The buttons stay in view however large the text is.
        sheet.orientation=LinearLayout.VERTICAL;scroll.addView(box);sheet.addView(scroll,LinearLayout.LayoutParams(-1,-2,1f))
        sheet.addView(LinearLayout(activity).apply{setPadding(dp(20),0,dp(12),dp(4));addView(on,LinearLayout.LayoutParams(-2,-2));addView(audio,LinearLayout.LayoutParams(-2,-2))},LinearLayout.LayoutParams(-1,-2))
        addView(sheet,LayoutParams(-1,-2,Gravity.BOTTOM))
        visibility=View.GONE;importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_YES
        isClickable=false
    }
    private fun TextView.show(value:String?){text=value.orEmpty();visibility=if(value.isNullOrBlank())View.GONE else View.VISIBLE}
    fun show(away:String,value:StoryCompanion.Return,canOffer:Boolean){
        heading.show("You were here $away")
        setRecap(value.recap);lines.show(value.lastLines?.let{"… $it"})
        pause.show(value.pause?.let(::pauseLabel))
        offerLink.visibility=if(canOffer&&value.recap==null)View.VISIBLE else View.GONE
        visibility=View.VISIBLE
    }
    fun setRecap(value:String?){recap.show(value);recapLabel.visibility=recap.visibility;if(value!=null)offerLink.visibility=View.GONE}
    fun appearance(p:ReaderStyle.Paper){
        for(v in listOf(recap,lines))v.setTextColor(p.ink)
        for(v in listOf(heading,recapLabel,pause))v.setTextColor(p.muted)
        for(b in listOf(on,audio,offerLink)){b.setTextColor(p.ink);b.setBackgroundColor(Color.TRANSPARENT)}
        on.typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)
        sheet.background=GradientDrawable().apply{setColor(p.back);setStroke(dp(1),p.rule);cornerRadii=floatArrayOf(dp(18).toFloat(),dp(18).toFloat(),dp(18).toFloat(),dp(18).toFloat(),0f,0f,0f,0f)}
    }
    companion object{
        fun pauseLabel(p:StoryCompanion.Pause)="About ${p.minutes} min to "+when(p.kind){
            StoryText.Pause.CHAPTER->"the end of this chapter";StoryText.Pause.SCENE->"the next break";StoryText.Pause.PARAGRAPH->"a good place to stop"}
        fun away(ms:Long):String{
            val h=ms/3_600_000
            return when{h<1->"a little while ago";h<2->"an hour ago";h<20->"$h hours ago";h<48->"yesterday";h<24*14->"${h/24} days ago";h<24*60->"${h/(24*7)} weeks ago";else->"a while ago"}
        }
    }
}

/** Joins the open book, the return card, the running recap and the home-screen lines.
 * MainActivity reports what happened; nothing here moves the page or starts audio by itself. */
internal class ReturnPage(private val activity:FragmentActivity,host:FrameLayout,private val nano:NanoReadingLink,
    private val paper:()->ReaderStyle.Paper,listen:()->Unit){
    companion object{
        const val LINES_AFTER=2L*3600_000;const val RECAP_AFTER=20L*3600_000
        private const val OFFERS=3
        private val writes=CoroutineScope(SupervisorJob()+Dispatchers.IO.limitedParallelism(1))
    }
    private val card=ReturnCard(activity,{hide()},{hide();listen()},{hide();nano.offerRecaps{prepare()}})
    private val pill=Button(activity).apply{
        isAllCaps=false;textSize=14f;minHeight=dp(48);stateListAnimator=null;visibility=View.GONE;setPadding(dp(18),0,dp(18),0)
        setOnClickListener{keepGoing()}
    }
    private val prefs=activity.getSharedPreferences("quiet-return",android.content.Context.MODE_PRIVATE)
    var companion:StoryCompanion?=null;private set
    private var book:String?=null;private var work:Job?=null;private var placing:Job?=null
    private var reading=false;private var page:Any?=null;private var cardPage:Any?=null;private var awaitingRecap=false
    private var stop:StoryCompanion.Pause?=null;private var pageChars=1200
    private fun dp(v:Int)=Math.round(v*activity.resources.displayMetrics.density)
    init{
        host.addView(card,FrameLayout.LayoutParams(-1,-1))
        host.addView(pill,FrameLayout.LayoutParams(-2,dp(48),Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply{bottomMargin=dp(12)})
        nano.onInteractive={companion?.interrupt()}
        nano.onReady={activity.lifecycleScope.launch{delay(300);prepare()}} // after the availability check itself has ended
    }
    val showing get()=card.visibility==View.VISIBLE
    /** Mentioned on at most three returns, then only under Story so far. */
    private fun offerRecaps():Boolean{
        val shown=prefs.getInt("offers",0)
        if(!nano.isCandidate()||nano.recapsEnabled()||shown>=OFFERS)return false
        prefs.edit().putInt("offers",shown+1).apply();return true
    }
    fun hide(){card.visibility=View.GONE;cardPage=null}
    fun appearance(){val p=paper();card.appearance(p);pill.setTextColor(p.ink)
        pill.background=GradientDrawable().apply{setColor(p.back);setStroke(dp(1),p.rule);cornerRadius=dp(24).toFloat()}}
    fun visible(value:Boolean){reading=value;if(!value){hide();pill.visibility=View.GONE}}
    private fun spine(pub:Publication,l:Locator)=l.href.toString().substringBefore('#').let{h->pub.readingOrder.indexOfFirst{it.href.toString().substringBefore('#')==h}}
    private suspend fun StoryCompanion.place(pub:Publication,l:Locator)=locate(spine(pub,l),l.text.highlight,l.text.before,l.text.after,l.locations.progression)

    fun open(id:String,pub:Publication,language:String){
        if(book==id&&companion!=null)return
        close();book=id
        val app=activity.applicationContext
        // A few chapters at most; search walks the book without keeping it in memory.
        val cache=object:LinkedHashMap<Int,List<String>>(8,.75f,true){override fun removeEldestEntry(e:MutableMap.MutableEntry<Int,List<String>>)=size>3}
        companion=StoryCompanion(id,activity.lifecycleScope,language,pub.readingOrder.size,{s->
            synchronized(cache){cache[s]}?:withContext(Dispatchers.IO){
                val res=pub.get(pub.readingOrder[s])
                val ps=if(res==null)emptyList() else try{SourceResolver.paragraphs(res.read().getOrElse{byteArrayOf()})}finally{res.close()}
                synchronized(cache){cache[s]=ps};ps
            }
        },StoryNotes.read(app,id),{n->val snapshot=n.encode();writes.launch{runCatching{StoryNotes.write(app,id,snapshot)}}},
            {if(activity.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED))nano.storyModel() else null},{System.currentTimeMillis()})
        companion!!.onRecap={if(showing&&awaitingRecap)companion?.let{c->c.place?.let{at->c.state.recapFor(at)?.let{awaitingRecap=false;card.setRecap(it.text)}}}}
    }
    /** The reader is on screen after [gap] ms away. [visibleAnchor] measures the page if the saved place has no text. */
    fun arrive(pub:Publication,saved:Locator?,gap:Long,visibleAnchor:suspend ()->Locator?){
        val c=companion?:return
        work?.cancel();work=activity.lifecycleScope.launch{
            try{
                val at=saved?.let{c.place(pub,it)}?:visibleAnchor()?.let{c.place(pub,it)}?:return@launch
                if(c!==companion)return@launch
                if(c.place==null)c.opened(at)
                val value=c.returning(at)
                stop=value.pause
                if(gap>=LINES_AFTER&&reading&&c===companion&&(value.lastLines!=null||value.recap!=null)){
                    val long=gap>=RECAP_AFTER
                    awaitingRecap=long&&value.recap==null;cardPage=page
                    card.show(ReturnCard.away(gap),if(long)value else value.copy(recap=null),long&&offerRecaps())
                }
                prepare()
            }catch(e:CancellationException){throw e}catch(_:Exception){/* The book is already open. Losing the card must never matter. */}
        }
    }
    /** A settled place, silent or heard. */
    fun moved(pub:Publication,l:Locator,listening:Boolean){
        val c=companion?:return
        if(listening&&placing?.isActive==true)return // narration reports every few words
        placing?.cancel();placing=activity.lifecycleScope.launch{
            try{
                val at=c.place(pub,l)?:return@launch
                val from=c.place
                if(from==null)c.opened(at) else c.moved(at,listening)
                val step=if(from==null)null else c.distance(from,at)
                if(!listening&&step!=null&&step in 200..ReadingTrail.PAGE)pageChars=step
                checkPause(c,at)
                if(NextLines.enabled(activity))c.nextLines(at)?.let{NextLines.save(activity,c.bookId,it)}
                if(!listening)prepare()
            }catch(e:CancellationException){throw e}catch(_:Exception){}
        }
    }
    /** [byReader] is false while the page is still being laid out and restored. */
    fun pageTurned(page:Any,byReader:Boolean){
        val same=this.page==page;this.page=page
        if(!byReader){cardPage=page;return}
        if(same)return
        if(!showing){if(pill.visibility==View.VISIBLE){pill.visibility=View.GONE;stop=null};return}
        if(cardPage!=page)hide()
    }
    private suspend fun checkPause(c:StoryCompanion,at:Place){
        val s=stop?:return
        val left=c.distance(at,s.stop)
        if(left==null){if(at>s.stop)stop=null;return}
        if(left<=pageChars&&reading&&!showing){
            pill.text=(when(s.kind){StoryText.Pause.CHAPTER->"The chapter ends here";StoryText.Pause.SCENE->"There’s a break on this page";else->"A good place to stop"})+"  ·  Keep going"
            pill.contentDescription="A good place to stop is on this page. Your place is saved. Tap to keep going."
            pill.visibility=View.VISIBLE
        }
    }
    private fun keepGoing(){
        pill.visibility=View.GONE
        val c=companion?:return;val from=stop?.stop?:return;stop=null
        activity.lifecycleScope.launch{
            stop=runCatching{c.pauseAfter(from)?.takeIf{it.stop>from}?:if(c.has(from.spine+1))c.pauseAfter(Place(from.spine+1,0,0)) else null}.getOrNull()
        }
    }
    fun prepare(){companion?.prepare()}
    fun stop(){companion?.interrupt();pill.visibility=View.GONE;hide();NextLines.refresh(activity)}
    fun close(){work?.cancel();placing?.cancel();companion?.close();companion=null;book=null;stop=null;page=null;hide();pill.visibility=View.GONE}

    private fun dialog()=QuietDialogs.builder(activity,paper())
    fun who(name:String){
        val c=companion?:return;val at=c.place
        val asked=name.trim().replace(Regex("\\s+")," ")
        if(at==null||asked.length !in 2..60){message("Who’s this?","Select just the name.");return}
        activity.lifecycleScope.launch{
            val found=try{c.who(asked,at)}catch(e:CancellationException){throw e}catch(_:Exception){null}
            if(c!==companion||activity.isFinishing)return@launch
            if(found?.first==null){message(asked,"Not mentioned before this page.");return@launch}
            val body={summary:String?->buildString{
                if(summary!=null)append(summary).append("\nMade on this phone. It can be wrong.\n\n")
                append("First seen\n").append(found.first.text)
                if(found.recent.isNotEmpty())append("\n\nMost recently\n").append(found.recent.takeLast(2).joinToString("\n\n"){it.text})
            }}
            val d=dialog().setTitle(asked).setMessage(body(null)).setPositiveButton("Back to the book",null).create()
            d.show()
            val summary=try{c.describe(asked,found)}catch(e:CancellationException){throw e}catch(_:Exception){null}
            if(summary!=null&&d.isShowing)d.setMessage(body(summary))
        }
    }
    fun storySoFar(){
        val c=companion?:return;val at=c.place
        activity.lifecycleScope.launch{
        val recap=at?.let{c.recapNear(it)?.text};val notes=at?.let{c.state.notesBefore(it)}.orEmpty().takeLast(12)
        val empty=recap==null&&notes.isEmpty()
        dialog().setTitle("Story so far").setMessage(when{
            !empty->listOfNotNull(recap,notes.takeIf{it.isNotEmpty()}?.let{"Earlier\n"+it.joinToString("\n\n"){n->n.text}},"Made on this phone from pages you’ve read. It can be wrong.").joinToString("\n\n")
            !nano.recapsEnabled()->"Short notes about what you’ve read, made on this phone, so you can pick the book up again after a few days."
            nano.storyModel()==null->"The phone’s model isn’t ready yet. Your notes will appear here once it is."
            else->"Nothing yet. Notes appear after a few pages of reading."
        }).setPositiveButton("Back to the book",null).apply{
            if(!nano.recapsEnabled())setNeutralButton("Turn on"){_,_->nano.offerRecaps{prepare()}}
            else setNeutralButton("Options"){_,_->dialog().setTitle("Short recaps").setItems(arrayOf("Turn recaps off","Delete the notes for this book")){_,i->
                if(i==0){nano.setRecaps(false);c.interrupt()}else c.forget()
            }.setNegativeButton("Back",null).show()}
        }.show()
        }
    }
    private fun message(title:String,text:String){dialog().setTitle(title).setMessage(text).setPositiveButton("Back to the book",null).show()}
}
