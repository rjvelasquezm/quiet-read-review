package com.quietpixel.readiumlab

import org.json.JSONTokener
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/** Exact source quotes from real rendered word rectangles. Restricted to the
 * current and next two LTR columns; do not guess audio timestamps. */
internal data class PageSpeechBoundary(val page:Int,val quote:String,val before:String,val after:String,val selector:String="",
    val startFromResourceBeginning:Boolean=false) {
    fun locator(base:Locator):Locator=base.copy(text=Locator.Text(before=before,highlight=quote,after=after),
        // Readium HTML ContentIterator accepts a block CSS selector. A stale
        // progression of 1.0 overrides it and jumps to resource end; a stale
        // fragment can override the visual destination. Discard both.
        locations=if(selector.isBlank())base.locations else Locator.Locations(otherLocations=mapOf("cssSelector" to selector)))
    /** Readium 3.4 uses zero as both a legitimate first element and its
     * unset start-index sentinel. If a first authored block emits multiple
     * elements (br/media/nested blocks), its CSS seek can silently skip the
     * first line. Start the iterator at resource zero for that block; still
     * apply the exact quote in the engine. Preserve the visual CSS identity. */
    fun iteratorLocator(base:Locator):Locator =
        if(startFromResourceBeginning)base.copy(locations=Locator.Locations()) else locator(base)
}
internal object PageSpeechMatch {
    private data class Normalized(val text:String,val offsets:IntArray)
    private fun normalized(s:String):Normalized{
        val text=StringBuilder();val offsets=ArrayList<Int>()
        var white=false
        for(i in s.indices){val c=s[i]
            // Readium 3.4 strips these discretionary/invisible characters from
            // the emitted text. Keep the raw output offset for every real glyph.
            if(c=='\u00AD'||c=='\u200B')continue
            if(c.isWhitespace()||Character.isSpaceChar(c)){if(text.isNotEmpty())white=true;continue}
            if(white){text.append(' ');offsets.add(i-1);white=false};text.append(c);offsets.add(i)}
        return Normalized(text.toString(),offsets.toIntArray())
    }
    fun find(s:String,b:PageSpeechBoundary):Int?{
        val source=normalized(s);val q=normalized(b.quote).text
        if(q.isBlank()||q.codePoints().noneMatch{Character.isLetterOrDigit(it)})return null
        val before=normalized(b.before).text.takeLast(48);val after=normalized(b.after).text.take(48)
        fun positions(phrase:String):List<Int>{
            val matches=mutableListOf<Int>();var from=0
            while(from<=source.text.length-phrase.length){
                val p=source.text.indexOf(phrase,from);if(p<0)break
                val end=p+phrase.length
                if((p==0||!Character.isLetterOrDigit(source.text.codePointBefore(p)))&&
                    (end==source.text.length||!Character.isLetterOrDigit(source.text.codePointAt(end))))matches.add(p)
                // Overlapping identical phrases are still ambiguous.
                from=p+1
            }
            return matches
        }
        data class Context(val available:Boolean,val agrees:Boolean,val substantial:Boolean)
        fun context(p:Int,phrase:String,following:String):Context {
            // Avoid allocating the chapter-sized prefix/suffix for every repeated
            // occurrence. Compare at most the context that was actually captured.
            val prefix=source.text.substring((p-before.length-1).coerceAtLeast(0),p).trimEnd()
            val afterStart=p+phrase.length
            val suffix=source.text.substring(afterStart,(afterStart+following.length+1).coerceAtMost(source.text.length)).trimStart()
            // The SDK utterance may start/end inside the DOM run. Require any
            // comparable context to agree on both sides; a matching side cannot
            // override contradictory evidence on the other side.
            val left=minOf(prefix.length,before.length)
            val right=minOf(suffix.length,following.length)
            val b=left>0;val a=right>0
            val fits=(!b||prefix.takeLast(left)==before.takeLast(left))&&
                (!a||suffix.take(right)==following.take(right))
            return Context(b||a,fits,left>=12||right>=12)
        }
        val matches=positions(q)
        // A quote unique within this utterance is not necessarily unique in a
        // long authored block. Reject if there is contradictory local context.
        if(matches.size==1){
            val p=matches.single()
            val ctx=context(p,q,after)
            // Even 1-11 characters can disprove a repeated phrase. If a
            // target carries context and this whole utterance carries none,
            // accepting its quote alone cannot establish the intended place.
            return source.offsets[p].takeIf{ctx.agrees&&(ctx.available||(before.isEmpty()&&after.isEmpty()))}
        }
        val contextual=matches.filter{p->context(p,q,after).let{it.available&&it.agrees}}
        contextual.singleOrNull()?.let{return source.offsets[it]}
        // The four-word visible anchor can straddle a Readium utterance boundary.
        // Accept a shortened prefix ONLY if it is at the exact source tail and
        // matches preceding DOM context. No isolated common-word guessing.
        if(matches.isEmpty()){
            val words=q.split(' ')
            for(n in words.size-1 downTo 1){
                val prefix=words.take(n).joinToString(" ")
                val candidate=positions(prefix).filter{p->p+prefix.length==source.text.length&&context(p,prefix,words.drop(n).joinToString(" ")+" "+after).let{it.substantial&&it.agrees}}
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
    /** Shared source-run mapping for the viewport and the already-visible test.
     * Never concatenate across a footnote/noteref, nested authored block, hard
     * line break, media boundary, or language change. Readium 3.4's iterator
     * emits these boundaries separately (and may retain text inside a note).
     * The anchor must therefore prove a contiguous prose quote, not invent a
     * sentence by concatenating the DOM on either side of a note. Ordinary
     * inline emphasis is preserved, including words split across inline tags.
     *
     * Mapping uses UTF-16 offsets in DOM Text nodes. Geometry operates in
     * source order. A large Text node is searched with conservative range
     * bounding boxes and small leaf chunks, not an arbitrary chapter-prefix
     * node/word cap and not a binary assumption about CSS column order. */
    private val domHelpers="""
        const blockTags='p,h1,h2,h3,h4,h5,h6,div,section,article,li,dt,dd,blockquote,pre,td,th,caption,figcaption,aside,header,footer,address,main,body';
        const noteTypes=new Set(['noteref','footnote','endnote','rearnote','annotation','annoref']);
        const excludedCache=new WeakMap(),blockCache=new WeakMap(),maps=new WeakMap();
        const white=c=>!c||/\s/u.test(c);
        const readable=s=>/[\p{L}\p{N}]/u.test(s);
        const excluded=e=>{
          if(!e)return false;
          if(excludedCache.has(e))return excludedCache.get(e);
          const words=v=>(v||'').toLowerCase().trim().split(/\s+/u);
          const note=[...words(e.getAttribute('epub:type')||e.getAttributeNS('http://www.idpf.org/2007/ops','type')),...words(e.getAttribute('role'))]
            .some(t=>noteTypes.has(t)||t.startsWith('doc-')&&noteTypes.has(t.slice(4)));
          const own=note||e.matches('script,style,noscript,svg,math,textarea,template,nav,[hidden],[aria-hidden="true"]');
          const value=own||excluded(e.parentElement);
          excludedCache.set(e,value);return value;
        };
        const blockFor=e=>{
          if(blockCache.has(e))return blockCache.get(e);
          const block=e.closest(blockTags)||document.body;
          blockCache.set(e,block);return block;
        };
        const selector=e=>{let a=[];while(e&&e!==document.body){let k=1,s=e;while(s=s.previousElementSibling)if(s.tagName===e.tagName)k++;a.unshift(e.tagName.toLowerCase()+':nth-of-type('+k+')');e=e.parentElement;}return 'body'+(a.length?' > '+a.join(' > '):'');};
        const langCache=new WeakMap();
        const lang=e=>{if(!e)return '';if(langCache.has(e))return langCache.get(e);
          const value=e.getAttribute('xml:lang')||e.getAttribute('lang')||lang(e.parentElement);
          langCache.set(e,value);return value;};
        const mapFor=block=>{
          if(maps.has(block))return maps.get(block);
          const runs=[],byNode=new WeakMap();
          let parts=[],chunks=[],len=0,runLang=null;
          const flush=()=>{
            if(parts.length){
              const run={text:chunks.join(''),parts,block};
              runs.push(run);for(const p of parts)byNode.set(p.node,{run,offset:p.start});
            }
            parts=[];chunks=[];len=0;runLang=null;
          };
          const visit=n=>{
            if(n.nodeType===Node.TEXT_NODE){
              const value=n.textContent||'',language=lang(n.parentElement);
              if(runLang!==null&&runLang!==language)flush();
              runLang=language;
              if(value){parts.push({node:n,start:len,end:len+value.length});chunks.push(value);len+=value.length;}
            }else if(n.nodeType===Node.ELEMENT_NODE){
              const e=n;
              if(excluded(e)||e!==block&&(e.matches(blockTags)||e.matches('br,hr,img,audio,video'))){flush();return;}
              // Hidden ancestors may carry ordinary prose but never constitute
              // a visible/contiguous speech anchor.
              const style=getComputedStyle(e);
              if(style.display==='none'||style.visibility==='hidden'||style.visibility==='collapse'){flush();return;}
              for(let child=e.firstChild;child;child=child.nextSibling)visit(child);
            }
          };
          visit(block);flush();const result={runs,byNode};maps.set(block,result);return result;
        };
        const logicalWord=(run,index)=>{
          const text=run.text;
          if(index>=text.length||white(text[index]))return null;
          let lo=index,hi=index+1;
          while(lo>0&&!white(text[lo-1]))lo--;
          while(hi<text.length&&!white(text[hi]))hi++;
          return {lo,hi};
        };
        const place=(run,index,end)=>{
          // Find the exact DOM range endpoint (UTF-16), including when a word
          // spans multiple inline nodes. At a shared edge, start belongs to the
          // next node and end to the preceding one.
          const parts=run.parts;let lo=0,hi=parts.length-1;
          while(lo<hi){const mid=(lo+hi)>>1;if(end?parts[mid].end>=index:parts[mid].end>index)hi=mid;else lo=mid+1;}
          const part=parts[lo];return [part.node,index-part.start];
        };
        const sourceRange=(range,run,lo,hi)=>{
          const a=place(run,lo,false),b=place(run,hi,true);
          range.setStart(a[0],a[1]);range.setEnd(b[0],b[1]);
        };
        const startSafe=(s,i)=>i>0&&i<s.length&&/[\uDC00-\uDFFF]/u.test(s[i])?i-1:i;
        const endSafe=(s,i)=>i>0&&i<s.length&&/[\uD800-\uDBFF]/u.test(s[i-1])?i+1:i;
        const exactQuote=(run,word,page,firstBlock)=>{
          const s=run.text,at=word.lo;let end=word.hi;
          if(!readable(s.slice(at,end)))return null;
          // Peek at most three more complete words without scanning the rest
          // of a multi-megabyte authored text node.
          for(let i=1;i<4;i++){
            let next=end;while(next<s.length&&white(s[next]))next++;
            if(next===s.length)break;
            end=next+1;while(end<s.length&&!white(s[end]))end++;
          }
          if(end-at>4096)return null;
          return {page,quote:s.slice(at,end),before:s.slice(startSafe(s,Math.max(0,at-55)),at),after:s.slice(end,endSafe(s,Math.min(s.length,end+55))),selector:selector(run.block),startFromResourceBeginning:run.block===firstBlock&&!!run.block.querySelector("br,hr,img,audio,video,"+blockTags)};
        };
        // Only normalize whitespace and characters Readium removes from
        // speech. Keep a reversible table of DOM UTF-16 offsets.
        const normalized=text=>{
          let s='',map=[],space=false,spaceAt=0;
          for(let i=0;i<text.length;i++){
            const c=text[i];
            if(c==='\u00ad'||c==='\u200b')continue;
            if(white(c)){if(s&&!space){space=true;spaceAt=i;}continue;}
            if(space){s+=' ';map.push(spaceAt);space=false;}
            s+=c;map.push(i);
          }
          return {s,map};
        };
    """.trimIndent()

    /** A highlight already on this page should not ask the WebView to navigate
     * again. Confirm actual authored first-word geometry; no prefix-node cap,
     * and no ambiguous duplicate or partial-inline quote. */
    suspend fun visible(nav:EpubNavigatorFragment,locator:Locator):Boolean {
        val quote=locator.text.highlight.orEmpty().trim()
        if(quote.codePoints().noneMatch{Character.isLetterOrDigit(it)})return false
        val quoted=org.json.JSONObject.quote(quote)
        val supplied=org.json.JSONObject.quote(locator.locations.otherLocations["cssSelector"] as? String ?: "")
        val script="""(()=>{try{
          $domHelpers
          const q=normalized($quoted).s,w=window.innerWidth,h=window.innerHeight,r=document.createRange(),selected=$supplied;
          if(!q||!readable(q))return false;
          let blocks;
          if(selected){
            const matches=document.querySelectorAll(selected);
            if(matches.length!==1||excluded(matches[0]))return false;
            blocks=[blockFor(matches[0])];
          }else blocks=[document.body,...document.body.querySelectorAll(blockTags)];
          let count=0,visible=false;
          for(const block of new Set(blocks)){
            if(excluded(block))continue;
            for(const run of mapFor(block).runs){
              const t=normalized(run.text);
              for(let p=t.s.indexOf(q);p>=0;p=t.s.indexOf(q,p+1)){
                const word=logicalWord(run,t.map[p]);
                if(!word||word.lo!==t.map[p])continue;
                // A single letter is a valid heading, but not a prefix of a word.
                // Count only actual full-word occurrences, never substring hits.
                const tail=t.map[p+q.length-1]+1;
                if(tail<run.text.length&&/[\p{L}\p{N}]/u.test(run.text.slice(tail,tail+2).match(/^./u)?.[0]||"")&&/[\p{L}\p{N}]$/u.test(q))continue;
                if(++count>1)return false;
                sourceRange(r,run,word.lo,word.hi);
                const rects=[...r.getClientRects()].filter(a=>a.width>0&&a.height>0);
                visible=rects.length>0&&rects.every(a=>a.left>=-1&&a.right<=w+1&&a.top>=-1&&a.bottom<=h+1);
              }
            }
          }
          return count===1&&visible;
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
        val viewportWidth:Double,val viewportHeight:Double,val scrollWidth:Double,val columnCount:Int,val shifts:List<Double>,val verticalOffset:Double=0.0,val readableIntersection:Boolean=false){
        fun settledWith(other:Snapshot):Boolean =
            kotlin.math.abs(offset-other.offset)<0.75&&kotlin.math.abs(verticalOffset-other.verticalOffset)<0.75&&kotlin.math.abs(stride-other.stride)<0.75&&
                viewportWidth==other.viewportWidth&&viewportHeight==other.viewportHeight&&
                scrollWidth==other.scrollWidth&&columnCount==other.columnCount&&shifts==other.shifts&&points==other.points&&readableIntersection==other.readableIntersection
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
        val points=(0 until items.length()).map{val p=items.getJSONObject(it);PageSpeechBoundary(p.getInt("page"),p.getString("quote"),p.getString("before"),p.getString("after"),p.getString("selector"),p.optBoolean("startFromResourceBeginning",false))}.filter{it.quote.isNotBlank()}
        val shifts=o.getJSONArray("shifts")
        Snapshot(points,o.getDouble("offset"),o.getDouble("stride"),o.getDouble("w"),o.getDouble("h"),o.getDouble("scrollWidth"),o.getInt("columns"),(0 until shifts.length()).map{shifts.getDouble(it)},o.optDouble("verticalOffset",0.0),o.optBoolean("readableIntersection",false))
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
          $domHelpers
          const tw=document.createTreeWalker(document.body,NodeFilter.SHOW_TEXT),r=document.createRange(),span=document.createRange(),out={};
          const intersects=(a,shift)=>a.width>0&&a.height>0&&a.right>shift-1&&a.left<shift+w+1&&a.bottom>0&&a.top<h;
          const fullyVisible=(a,shift)=>a.width>0&&a.height>0&&a.left>=shift-1&&a.right<=shift+w+1&&a.top>=-1&&a.bottom<=h+1;
          // Range bounding boxes are only a conservative pruning test. A
          // wrapped/fragmented interval may overlap several columns; search
          // both children in authored order and require real word rectangles.
          const pending=(range,indices)=>{const box=range.getBoundingClientRect();
            return indices.filter(i=>!out[i]&&intersects(box,shifts[i]));};
          const all=shifts.map((_,i)=>i);
          let n,firstBlock=null,readableIntersection=false;
          while((n=tw.nextNode())&&Object.keys(out).length<shifts.length){
            const p=n.parentElement,s=n.textContent;if(!p||!s.trim()||excluded(p))continue;
            // First authored text block, independent of scroll position.
            if(!firstBlock)firstBlock=blockFor(p);
            r.selectNodeContents(n);const wanted=pending(r,all);
            if(!wanted.length)continue;
            const info=mapFor(blockFor(p)).byNode.get(n);
            if(!info){
              // A visible node with unreadable geometry/mapping is not proof
              // that this is an image-only/non-text viewport.
              if(wanted.includes(0)&&readable(s))readableIntersection=true;
              continue;
            }
            const run=info.run;
            const search=(lo,hi,indices)=>{
              if(hi<=lo)return;
              r.setStart(n,lo);r.setEnd(n,hi);
              const here=pending(r,indices);if(!here.length)return;
              if(hi-lo>512){
                const middle=lo+Math.floor((hi-lo)/2);
                search(lo,middle,here);search(middle,hi,here);return;
              }
              // Align the small leaf to full tokens. A word crossing the
              // chunk/inline boundary may start outside a visible leaf.
              // Check its true geometry rather than classifying as empty.
              let start=lo,end=hi;
              if(start>0&&!white(s[start-1])){
                while(start>0&&!white(s[start-1])&&lo-start<4096)start--;
                if(start>0&&!white(s[start-1])){
                  if(here.includes(0))readableIntersection=true;
                  return;
                }
              }
              while(end<s.length&&!white(s[end]))end++;
              const leaf=s.slice(start,end);
              for(const m of leaf.matchAll(/\S+/gu)){
                const offset=start+m.index;if(offset>=hi)break;
                if(here.every(i=>out[i]))break;
                const word=logicalWord(run,info.offset+offset);if(!word||!readable(run.text.slice(word.lo,word.hi)))continue;
                sourceRange(span,run,word.lo,word.hi);
                const rects=[...span.getClientRects()].filter(a=>a.width>0&&a.height>0);
                if(here.includes(0)&&rects.some(a=>intersects(a,0)))readableIntersection=true;
                for(const i of here){
                  if(out[i]||!rects.length||!rects.every(a=>fullyVisible(a,shifts[i])))continue;
                  const quote=exactQuote(run,word,$page+i,firstBlock);if(quote)out[i]=quote;
                }
              }
            };
            search(0,s.length,wanted);
          }
          return JSON.stringify({points:Object.keys(out).map(k=>out[k]),offset,stride,w,h,scrollWidth,columns,shifts,verticalOffset,readableIntersection});
        }catch(e){return null;}})()"""
        val raw=ReaderAnchor.probe{nav.evaluateJavascript(script)}?:return null
        return decode(raw)
    }
    /** Manual start must measure the visible viewport itself, including vertical
     * scrolling. A future-column prediction or saved locator is never authority.
     * Read only the current window; a second matching snapshot proves stability.
     * Do not demand a horizontal snapped index for a vertically scrolled page. */
    internal sealed interface CurrentResult{
        data class Found(val points:List<PageSpeechBoundary>):CurrentResult
        data object Empty:CurrentResult
        data object Unavailable:CurrentResult
    }
    internal fun classify(prior:Snapshot,next:Snapshot):CurrentResult{
        if(!prior.settledWith(next))return CurrentResult.Unavailable
        if(next.points.isNotEmpty())return CurrentResult.Found(next.points)
        // A clipped word is still text. Do NOT advance a legitimate readable
        // page just because there is no fully visible word to use as anchor.
        return if(next.readableIntersection)CurrentResult.Unavailable else CurrentResult.Empty
    }
    suspend fun currentResult(nav:EpubNavigatorFragment,page:Int):CurrentResult{
        var prior=once(nav,page,false)?:return CurrentResult.Unavailable
        repeat(3){
            kotlinx.coroutines.delay(35)
            val next=once(nav,page,false)?:return CurrentResult.Unavailable
            when(val result=classify(prior,next)){
                is CurrentResult.Found->{
                    android.util.Log.d("QuietNarration","actual viewport start x=${next.offset} y=${next.verticalOffset} w=${next.viewportWidth} h=${next.viewportHeight}")
                    return result
                }
                CurrentResult.Empty->return result
                CurrentResult.Unavailable->Unit
            }
            prior=next
        }
        return CurrentResult.Unavailable
    }
    suspend fun current(nav:EpubNavigatorFragment,page:Int):List<PageSpeechBoundary> =
        (currentResult(nav,page) as? CurrentResult.Found)?.points.orEmpty()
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
