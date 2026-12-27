package com.quietpixel.readiumlab

import org.json.JSONTokener
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/** Exact source quotes from real rendered word rectangles. Restricted to the
 * current and next two LTR columns; do not guess audio timestamps. */
internal data class PageSpeechBoundary(val page:Int,val quote:String,val before:String,val after:String,val selector:String="") {
    fun locator(base:Locator):Locator=base.copy(text=Locator.Text(before=before,highlight=quote,after=after),
        // Readium HTML ContentIterator accepts a block CSS selector. A stale
        // progression of 1.0 overrides it and jumps to resource end; a stale
        // fragment can override the visual destination. Discard both.
        locations=if(selector.isBlank())base.locations else Locator.Locations(otherLocations=mapOf("cssSelector" to selector)))
}
internal object PageSpeechMatch {
    private data class Normalized(val text:String,val offsets:IntArray)
    private fun normalized(s:String):Normalized{
        val text=StringBuilder();val offsets=ArrayList<Int>()
        var white=false
        for(i in s.indices){val c=s[i];if(c.isWhitespace()||Character.isSpaceChar(c)){if(text.isNotEmpty())white=true;continue}
            if(white){text.append(' ');offsets.add(i-1);white=false};text.append(c);offsets.add(i)}
        return Normalized(text.toString(),offsets.toIntArray())
    }
    fun find(s:String,b:PageSpeechBoundary):Int?{
        val source=normalized(s);val q=normalized(b.quote).text
        if(q.isBlank())return null
        val before=normalized(b.before).text.takeLast(48);val after=normalized(b.after).text.take(48)
        fun positions(phrase:String):List<Int>{
            val matches=mutableListOf<Int>();var from=0
            while(from<=source.text.length-phrase.length){
                val p=source.text.indexOf(phrase,from);if(p<0)break
                val end=p+phrase.length
                if((p==0||!source.text[p-1].isLetterOrDigit())&&(end==source.text.length||!source.text[end].isLetterOrDigit()))matches.add(p)
                from=p+maxOf(1,phrase.length)
            }
            return matches
        }
        fun context(p:Int,phrase:String,following:String):Boolean {
            val prefix=source.text.substring(0,p).trimEnd()
            val suffix=source.text.substring(p+phrase.length).trimStart()
            // The authored source request may begin/end inside a DOM text node.
            // Only compare real shared context of sufficient length, never padding.
            val left=minOf(prefix.length,before.length)
            val right=minOf(suffix.length,following.length)
            return (left>=12&&prefix.takeLast(left)==before.takeLast(left))||
                (right>=12&&suffix.take(right)==following.take(right))
        }
        val matches=positions(q)
        if(matches.size==1)return source.offsets[matches.single()]
        val contextual=matches.filter{p->context(p,q,after)}
        contextual.singleOrNull()?.let{return source.offsets[it]}
        // The four-word visible anchor can straddle a Readium utterance boundary.
        // Accept a shortened prefix ONLY if it is at the exact source tail and
        // matches preceding DOM context. No isolated common-word guessing.
        if(matches.isEmpty()){
            val words=q.split(' ')
            for(n in words.size-1 downTo 1){
                val prefix=words.take(n).joinToString(" ")
                val candidate=positions(prefix).filter{p->p+prefix.length==source.text.length&&context(p,prefix,words.drop(n).joinToString(" ")+" "+after)}
                if(candidate.size==1)return source.offsets[candidate.single()]
            }
        }
        return null
    }
    /** Exact offsets, no text lost. Page starts become clip boundaries, so the
     * existing real playback-head callback marks the actual next page. */
    fun split(text:String,language:String,points:List<PageSpeechBoundary>,start:Int=0):List<SpeechSegments.Segment>{
        val base=SpeechSegments.narration(text.substring(start),language).map{SpeechSegments.Segment(it.start()+start,it.end()+start)}
        val cuts=points.mapNotNull{find(text,it)}.filter{it>start}.distinct().sorted()
        return base.flatMap{r->val inRange=cuts.filter{it>r.start()&&it<r.end()};(listOf(r.start())+inRange+listOf(r.end())).zipWithNext().mapNotNull{(a,b)->
            var lo=a;var hi=b;while(lo<hi&&text[lo].isWhitespace())lo++;while(hi>lo&&text[hi-1].isWhitespace())hi--
            if(lo<hi)SpeechSegments.Segment(lo,hi)else null}}
    }
}

@OptIn(ExperimentalReadiumApi::class)
internal object PageSpeechProbe {
    /** A highlight already on this page should not ask the WebView to navigate
     * again. Confirm actual rendered first-word geometry, not the estimated
     * publication progression. If uniqueness is unknown, ordinary locator.go
     * still owns navigation; never treat a text occurrence alone as proof. */
    suspend fun visible(nav:EpubNavigatorFragment,locator:Locator):Boolean {
        val quote=locator.text.highlight.orEmpty().trim()
        if(quote.length<3)return false
        val quoted=org.json.JSONObject.quote(quote)
        val script="""(()=>{try{
          const q=$quoted,w=window.innerWidth,h=window.innerHeight,tw=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT),r=document.createRange();
          let n,count=0,visible=0,seen=0;while((n=tw.nextNode())&&seen++<6000){
            const p=n.parentElement,s=n.textContent;if(!p||!s||p.closest('script,style,noscript,svg,math,textarea'))continue;
            for(let pos=s.indexOf(q);pos>=0;pos=s.indexOf(q,pos+q.length)){
              if(++count>1)return false;
              r.setStart(n,pos);r.setEnd(n,pos+Math.min(q.length,q.search(/\s/)>0?q.search(/\s/):q.length));
              if([...r.getClientRects()].some(x=>x.width>0&&x.height>0&&x.left>=0&&x.left<w&&x.bottom>0&&x.top<h))visible++;
            }
          }
          return count===1&&visible===1;
        }catch(e){return false;}})()"""
        val result=ReaderAnchor.probe{nav.evaluateJavascript(script)}?:return false
        return result.trim().trim('"')=="true"
    }

    /** All page anchors are first fully visible authored words in the actual
     * viewport. Predict future windows by the exact Readium scroll snap, not
     * the quotient of a word's center and a page width. A current page is
     * ALWAYS measured at shift zero, independently of the UI page index.
     *
     * The probe returns numeric geometry for diagnostics (never book text in
     * production logs). Snapshots must settle before a manual seek is made. */
    internal data class Snapshot(val points:List<PageSpeechBoundary>,val offset:Double,val stride:Double,
        val viewportWidth:Double,val viewportHeight:Double,val scrollWidth:Double,val columnCount:Int,val shifts:List<Double>,val verticalOffset:Double=0.0){
        fun settledWith(other:Snapshot):Boolean =
            kotlin.math.abs(offset-other.offset)<0.75&&kotlin.math.abs(verticalOffset-other.verticalOffset)<0.75&&kotlin.math.abs(stride-other.stride)<0.75&&
                viewportWidth==other.viewportWidth&&viewportHeight==other.viewportHeight&&
                scrollWidth==other.scrollWidth&&columnCount==other.columnCount&&shifts==other.shifts&&points==other.points
        fun snapped():Boolean {
            val nearest=kotlin.math.round(offset/stride)*stride
            return kotlin.math.abs(offset-nearest)<2.0||
                kotlin.math.abs(offset-(scrollWidth-viewportWidth).coerceAtLeast(0.0))<2.0
        }
    }
    private fun decode(raw:String):Snapshot? = runCatching{
        val token=JSONTokener(raw).nextValue()
        val o=if(token is String)org.json.JSONObject(token)else token as org.json.JSONObject
        val items=o.getJSONArray("points")
        val points=(0 until items.length()).map{val p=items.getJSONObject(it);PageSpeechBoundary(p.getInt("page"),p.getString("quote"),p.getString("before"),p.getString("after"),p.getString("selector"))}.filter{it.quote.isNotBlank()}
        val shifts=o.getJSONArray("shifts")
        Snapshot(points,o.getDouble("offset"),o.getDouble("stride"),o.getDouble("w"),o.getDouble("h"),o.getDouble("scrollWidth"),o.getInt("columns"),(0 until shifts.length()).map{shifts.getDouble(it)},o.optDouble("verticalOffset",0.0))
    }.getOrNull()

    private suspend fun once(nav:EpubNavigatorFragment,page:Int,future:Boolean=true):Snapshot?{
        val script="""(()=>{try{
          const w=window.innerWidth,h=window.innerHeight,root=document.documentElement,sc=document.scrollingElement;
          if(!sc||w<100||h<100||getComputedStyle(root).direction==='rtl')return null;
          const computed=getComputedStyle(root),columns=parseInt(computed.columnCount)||1;
          const stride=typeof Android!=='undefined'&&typeof Android.getViewportWidth==='function'?Android.getViewportWidth()/window.devicePixelRatio:w;
          if(!Number.isFinite(stride)||stride<100)return null;
          const offset=window.scrollX,verticalOffset=window.scrollY,scrollWidth=sc.scrollWidth;
          // Readium's scrollRight(false) calls R(T()+b), where R adds 1
          // before rounding down to a multiple of the SDK's viewport width.
          const snap=x=>{const at=x+1;return at-at%stride;};
          const shifts=[0];
          let cursor=offset;
          for(let i=1;i<=2&&$future;i++){
            const next=Math.min(snap(Math.min(cursor+stride,scrollWidth-stride)),Math.max(0,scrollWidth-w));
            if(next<=cursor+0.75)break;
            shifts.push(next-offset);cursor=next;
          }
          const tw=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT),r=document.createRange(),out={};
          let n,seen=0,wordScans=0;
          const intersects=(a,shift)=>a.width>0&&a.height>0&&a.right>shift-1&&a.left<shift+w+1&&a.bottom>0&&a.top<h;
          const fullyVisible=(a,shift)=>a.width>0&&a.height>0&&a.left>=shift-1&&a.right<=shift+w+1&&a.top>=-1&&a.bottom<=h+1;
          const selector=e=>{let a=[];while(e&&e!==document.body){let k=1,s=e;while(s=s.previousElementSibling)if(s.tagName===e.tagName)k++;a.unshift(e.tagName.toLowerCase()+':nth-of-type('+k+')');e=e.parentElement;}return 'body'+(a.length?' > '+a.join(' > '):'');};
          // The actual Readium content parser's startElement is compared to
          // the nearest block breadcrumb, never an inline em/span/strong.
          const blockFor=p=>p.closest('p,h1,h2,h3,h4,h5,h6,div,section,article,li,dt,dd,blockquote,pre,td,th,caption,figcaption,aside,header,footer,address,main,body')||document.body;
          const exactQuote=(node,m,words,k,p,page)=>{
            const block=blockFor(p),prefix=document.createRange();prefix.setStart(block,0);prefix.setEnd(node,m.index);
            const full=block.textContent||'',at=prefix.toString().length;
            if(full.slice(at,at+m[0].length)===m[0]){
              const rest=full.slice(at),match=[...rest.matchAll(/\S+/g)].slice(0,4);
              if(match.length){const tail=match[match.length-1],end=at+tail.index+tail[0].length;
                return {page,quote:full.slice(at,end),before:full.slice(Math.max(0,at-55),at),after:full.slice(end,end+55),selector:selector(block)};}
            }
            const s=node.textContent,last=words[Math.min(words.length-1,k+3)],end=last.index+last[0].length;
            return {page,quote:s.slice(m.index,end),before:s.slice(Math.max(0,m.index-55),m.index),after:s.slice(end,end+55),selector:selector(block)};
          };
          while((n=tw.nextNode())&&seen++<6000&&Object.keys(out).length<shifts.length){
            const p=n.parentElement,s=n.textContent;if(!p||!s.trim()||p.closest('script,style,noscript,svg,math,textarea'))continue;
            const style=getComputedStyle(p);if(style.visibility==='hidden'||style.display==='none')continue;
            r.selectNodeContents(n);const rects=[...r.getClientRects()];
            const wanted=shifts.map((shift,i)=>i).filter(i=>!out[i]&&rects.some(a=>intersects(a,shifts[i])));
            if(!wanted.length)continue;
            const words=[...s.matchAll(/\S+/g)];
            // Search authored order; no binary assumption on line/column order,
            // and no midpoint guess on fragmented or partially clipped glyphs.
            for(let k=0;k<words.length&&wordScans++<18000&&wanted.some(i=>!out[i]);k++){
              const m=words[k];r.setStart(n,m.index);r.setEnd(n,m.index+m[0].length);
              const glyphs=[...r.getClientRects()];
              for(const i of wanted){
                if(out[i]||!glyphs.some(a=>fullyVisible(a,shifts[i])))continue;
                out[i]=exactQuote(n,m,words,k,p,$page+i);
              }
            }
          }
          return JSON.stringify({points:Object.keys(out).map(k=>out[k]),offset,stride,w,h,scrollWidth,columns,shifts,verticalOffset});
        }catch(e){return null;}})()"""
        val raw=ReaderAnchor.probe{nav.evaluateJavascript(script)}?:return null
        return decode(raw)
    }
    /** Manual start must measure the visible viewport itself, including vertical
     * scrolling. A future-column prediction or saved locator is never authority.
     * Read only the current window; a second matching snapshot proves stability.
     * Do not demand a horizontal snapped index for a vertically scrolled page. */
    suspend fun current(nav:EpubNavigatorFragment,page:Int):List<PageSpeechBoundary>{
        var prior=once(nav,page,false)?:return emptyList()
        repeat(3){
            kotlinx.coroutines.delay(35)
            val next=once(nav,page,false)?:return emptyList()
            if(prior.settledWith(next)&&next.points.isNotEmpty()){
                android.util.Log.d("QuietNarration","actual viewport start x=${next.offset} y=${next.verticalOffset} w=${next.viewportWidth} h=${next.viewportHeight}")
                return next.points
            }
            prior=next
        }
        return emptyList()
    }
    suspend fun read(nav:EpubNavigatorFragment,page:Int):List<PageSpeechBoundary>{
        var prior=once(nav,page)?:return emptyList()
        // Real pagination callbacks and touch animations can precede settled WebView
        // layout. Require two identical independent inspections, not a fixed guess.
        repeat(5){
            kotlinx.coroutines.delay(if(it==0)55 else 75)
            val next=once(nav,page)?:return emptyList()
            if(prior.settledWith(next)&&next.snapped()){
                android.util.Log.d("QuietNarration","viewport settled page=$page x=${next.offset} stride=${next.stride} w=${next.viewportWidth} h=${next.viewportHeight} scrollWidth=${next.scrollWidth} columns=${next.columnCount} shifts=${next.shifts}")
                return next.points
            }
            prior=next
        }
        android.util.Log.d("QuietNarration","viewport did not settle page=$page x=${prior.offset} stride=${prior.stride} w=${prior.viewportWidth} h=${prior.viewportHeight} scrollWidth=${prior.scrollWidth} columns=${prior.columnCount} shifts=${prior.shifts} snapped=${prior.snapped()}")
        return emptyList()
    }
}
