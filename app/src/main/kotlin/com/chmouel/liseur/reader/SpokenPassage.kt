package com.chmouel.liseur.reader

import android.graphics.Rect
import com.chmouel.liseur.readaloud.ReadAloudWord
import com.chmouel.liseur.reader.chrome.visibleWebView
import com.chmouel.liseur.reader.progress.ExactLocatorAnchor
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubNavigatorFragment
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator

/**
 * Whether the sentence being read aloud is on screen, so the page
 * follows the voice only when it has gone off it. Going to every
 * sentence would scroll a scrolled book's text to the top of the
 * screen each time, and the listener would lose their line.
 */
internal object SpokenPassage {
    /**
     * [selection] marked with the first block on screen, where the voice
     * starts looking for it. Readium's selection names no element, and
     * the book's sentences can only be started from an element, so
     * without one the search would start at the top of the chapter and
     * give up long before a selection pages further in.
     */
    suspend fun startingPoint(navigator: EpubNavigatorFragment, selection: Locator): Locator {
        // An app-owned exact selector already names the same block as its
        // captured quote. A second firstVisibleElement query must not
        // replace it with a different block (or a later viewport).
        if (ExactLocatorAnchor.anchorIn(selection) != null) return selection
        val shown = try {
            navigator.firstVisibleElementLocator()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        } ?: return selection
        val selector = shown.locations.otherLocations[CSS_SELECTOR] as? String ?: return selection
        val href = ResourceAddress.canonicalPath(selection.href.toString())
        if (href == null || href != ResourceAddress.canonicalPath(shown.href.toString())) return selection
        return selection.copy(
            locations = selection.locations.copy(
                otherLocations = selection.locations.otherLocations + (CSS_SELECTOR to selector),
            ),
        )
    }

    /**
     * Readium's published locator can still name the previous resource
     * after the next WebView is visible. Do not pin that view's quote to
     * the previous href; a caller can retry the actual viewport instead.
     */
    suspend fun captureVisible(
        navigator: EpubNavigatorFragment,
        capture: suspend (Locator) -> Locator?,
    ): Locator? {
        val native = navigator.currentLocator.value
        val web = navigator.publicationViewOrNull?.let(::visibleWebView) ?: return null
        val beforeUrl = web.url
        if (!ResourceAddress.shows(beforeUrl, native.href.toString())) return null
        val captured = capture(native) ?: return null
        currentCoroutineContext().ensureActive()
        val now = navigator.currentLocator.value
        val shown = navigator.publicationViewOrNull?.let(::visibleWebView)
        return captured.takeIf {
            acceptsVisibleCapture(native, it, now, beforeUrl, shown?.url, shown === web)
        }
    }

    /** Only a verified quote in the same actual viewport can start local TTS. */
    internal fun acceptsVisibleCapture(
        native: Locator,
        captured: Locator,
        current: Locator,
        beforeUrl: String?,
        afterUrl: String?,
        sameView: Boolean,
    ): Boolean {
        val href = native.href.toString()
        return sameView && native == current && captured.href == native.href &&
            ResourceAddress.shows(beforeUrl, href) && ResourceAddress.shows(afterUrl, href) &&
            ExactLocatorAnchor.anchorIn(captured) != null
    }

    @OptIn(ExperimentalReadiumApi::class)
    suspend fun isShowing(navigator: EpubNavigatorFragment, locator: Locator): Boolean {
        val here = ResourceAddress.canonicalPath(navigator.currentLocator.value.href.toString())
        if (here == null || here != ResourceAddress.canonicalPath(locator.href.toString())) return false
        // Readium can put the next resource on screen before it says so,
        // so the view itself must show this resource, before the question
        // and after it.
        val web = navigator.publicationViewOrNull?.let(::visibleWebView)
        fun stillShown() = web != null && web === navigator.publicationViewOrNull?.let(::visibleWebView) &&
            ResourceAddress.shows(web.url, locator.href.toString())
        if (!stillShown()) return false
        val highlight = locator.text.highlight?.takeIf { it.isNotBlank() } ?: return false
        val script = script(
            selector = locator.locations.otherLocations[CSS_SELECTOR] as? String,
            before = locator.text.before.orEmpty().takeLast(BEFORE_CHARS),
            highlight = highlight,
        )
        val shown = try {
            navigator.evaluateJavascript(script)?.trim() == "true"
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        return shown && stillShown()
    }

    enum class WordViewport { VISIBLE, BEFORE, AFTER, OFFSCREEN, UNKNOWN }

    @OptIn(ExperimentalReadiumApi::class)
    suspend fun wordViewport(navigator: EpubNavigatorFragment, word: ReadAloudWord): WordViewport {
        val started = android.os.SystemClock.elapsedRealtime()
        fun unknown(reason: String): WordViewport {
            com.chmouel.liseur.tts.NarrationAudit.event("word_follow " + "geometry_unknown reason=$reason elapsed=${android.os.SystemClock.elapsedRealtime()-started} length=${word.sourceText.length} range=${word.sourceRange.first}..${word.sourceRange.last}", 0)
            return WordViewport.UNKNOWN
        }
        val href = word.utterance.href.toString()
        val web = navigator.publicationViewOrNull?.let(::visibleWebView) ?: return unknown("NO_WEBVIEW")
        val native = navigator.currentLocator.value
        if (!ResourceAddress.shows(web.url, native.href.toString())) return unknown("RESOURCE_NATIVE_MISMATCH")
        if (ResourceAddress.canonicalPath(native.href.toString()) != ResourceAddress.canonicalPath(href))
            return WordViewport.OFFSCREEN
        fun sameViewport() = navigator.currentLocator.value == native &&
            web === navigator.publicationViewOrNull?.let(::visibleWebView) &&
            ResourceAddress.shows(web.url, href)
        if (!sameViewport()) return unknown("VIEWPORT_BEFORE")
        val selector = word.utterance.locations.otherLocations[CSS_SELECTOR] as? String
            ?: return unknown("NO_SELECTOR")
        val bounds = Rect()
        if (!web.getLocalVisibleRect(bounds) || bounds.isEmpty) return unknown("NO_BOUNDS")
        val script = wordScript(word, selector, bounds)
        val answer = try {
            navigator.evaluateJavascript(script)?.trim()?.trim('"')
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
        currentCoroutineContext().ensureActive()
        if (!sameViewport()) return unknown("VIEWPORT_AFTER")
        val result = WordViewport.entries.firstOrNull { it.name == answer }
        return result ?: unknown(answer?.takeIf { it.startsWith("UNKNOWN:") && it.length < 64 } ?: "NO_RESULT")
    }

    // Only exact sentence occurrence and UTF16 span. No whole-block fallback.
    private fun wordScript(word: ReadAloudWord, selector: String, bounds: Rect): String = """
      (() => {
       const selector = ${JSONObject.quote(selector)};
       const source = ${JSONObject.quote(word.sourceText)};
       const before = ${JSONObject.quote(word.utterance.text.before.orEmpty())};
       const after = ${JSONObject.quote(word.utterance.text.after.orEmpty())};
       const wordStart = ${word.sourceRange.first}, wordEnd = ${word.sourceRange.last+1};
       const clipLeft = ${bounds.left}, clipTop = ${bounds.top}, clipRight = ${bounds.right}, clipBottom = ${bounds.bottom};

function normalizeUnits(parts, dropBlankParts=false) {
  let out="", map=[], pending=null;
  for (let part of parts) {
    if (dropBlankParts && !part.text.trim()) continue;
    // Deliberately iterate UTF-16 units: Range offsets are UTF-16.
    for (let i=0; i<part.text.length; i++) {
      const c=part.text[i];
      if(c==="\u200b" || c==="\u00ad") continue;
      const item={part:part.id,start:i,end:i+1};
      if(/\s/.test(c)){ if(out.length && !pending) pending=item; continue; }
      if(pending){out+=" ";map.push(pending);pending=null;}
      out+=c;map.push(item);
    }
  }
  return {text:out,map};
}
function mappedOccurrence(domParts, source, before, after, start, end) {
  if(!Number.isInteger(start)||!Number.isInteger(end)||start<0||end<=start||end>source.length) return null;
  const split=(i)=>i>0&&i<source.length&&/[\uD800-\uDBFF]/.test(source[i-1])&&/[\uDC00-\uDFFF]/.test(source[i]);
  if(split(start)||split(end)) return null;
  const dom=normalizeUnits(domParts,true);
  const needle=normalizeUnits([{id:0,text:source}]);
  if(!needle.text) return null;
  let matches=[];
  for(let i=dom.text.indexOf(needle.text);i>=0;i=dom.text.indexOf(needle.text,i+1))matches.push(i);
  if(matches.length!==1) {
    const b=normalizeUnits([{id:0,text:before||""}]).text;
    const a=normalizeUnits([{id:0,text:after||""}]).text;
    if(!b&&!a) return null;
    matches=matches.filter(i=>{
      const lead=dom.text.slice(0,i).trimEnd();
      const tail=dom.text.slice(i+needle.text.length).trimStart();
      // Full available context only. If Readium context extends outside
      // this block, this intentionally declines ambiguous repeats.
      return (!b||lead.endsWith(b))&&(!a||tail.startsWith(a));
    });
  }
  if(matches.length!==1)return null;
  let selected=[];
  for(let j=0;j<needle.map.length;j++){
    const u=needle.map[j];
    if(u.start>=start && u.end<=end) selected.push(j);
  }
  if(!selected.length)return null;
  const first=selected[0],last=selected[selected.length-1];
  // A word range must normalize to the same exact substring; do not
  // cut a character in the middle or include mapping beyond it.
  const requested=normalizeUnits([{id:0,text:source.slice(start,end)}]).text;
  if(!requested || needle.text.slice(first,last+1)!==requested)return null;
  const mapped=selected.map(j=>dom.map[matches[0]+j]);
  if(mapped.some(x=>!x))return null;
  const spans=[];
  for(const m of mapped){
    const prev=spans[spans.length-1];
    if(prev&&prev.part===m.part&&prev.end===m.start)prev.end=m.end;
    else spans.push({...m});
  }
  return {spans,word:requested,occurrence:matches[0], first,last, normalized:needle.text, sentenceUnits:dom.map.slice(matches[0],matches[0]+needle.text.length)};
}

  const block = (()=>{try{const found=document.querySelectorAll(selector);return found.length===1?found[0]:null}catch(e){return null}})();
  if(!block) return "UNKNOWN:BLOCK";
  if(!source || source.length>4096) return "UNKNOWN:SOURCE_LIMIT";
  const parts=[], nodes=[];
  let size=0;
  const walker=document.createTreeWalker(block,NodeFilter.SHOW_TEXT);
  for(let n;(n=walker.nextNode());){
    size+=n.data.length;
    if(size>200000)return "UNKNOWN:BLOCK_LIMIT";
    parts.push({id:nodes.length,text:n.data});
    nodes.push(n);
  }
  const match=mappedOccurrence(parts,source,before,after,wordStart,wordEnd);
  if(!match)return "UNKNOWN:SOURCE_MAPPING";
  const dpr=window.devicePixelRatio||1;
  const clip={l:Math.max(0,clipLeft/dpr),t:Math.max(0,clipTop/dpr),
    r:Math.min(window.innerWidth,clipRight/dpr),b:Math.min(window.innerHeight,clipBottom/dpr)};
  if(clip.r<=clip.l||clip.b<=clip.t)return "UNKNOWN:CLIP";
  const painted=n=>{
    if(!n||!n.parentElement)return false;
    for(let e=n.parentElement;e;e=e.parentElement){
      const st=getComputedStyle(e);
      if(st.display==="none"||st.visibility==="hidden"||st.visibility==="collapse"||Number(st.opacity)===0)return false;
    }
    return true;
  };
  const intersects=r=>r.width>0&&r.height>0&&r.right>clip.l&&r.left<clip.r&&r.top<clip.b&&r.bottom>clip.t;
  const range=document.createRange();
  function rects(span) {
    const n=nodes[span.part];
    if(!painted(n))return [];
    if(span.start<0||span.end>n.data.length||span.end<=span.start)return [];
    range.setStart(n,span.start);range.setEnd(n,span.end);
    return Array.from(range.getClientRects()).filter(r=>r.width>0&&r.height>0);
  }
  const active=match.spans.flatMap(rects);
  if(!active.length)return "UNKNOWN:NO_ACTIVE_RECTS";
  // Any glyph of the current *word* (not whole sentence) is sufficient:
  // a word split over a page has no sub-word clock. Move on the next word.
  if(active.some(intersects))return "VISIBLE";
  // Group exact non-whitespace source units into contiguous DOM runs.
  // This replaces a layout/style query per UTF16 unit with a query per
  // contiguous word fragment; whitespace-only rectangles cannot prove a page.
  function hasVisibleGlyph(from,to) {
    let span=null;
    const flush=()=>span!==null&&rects(span).some(intersects);
    for(let i=from;i<to;i++){
      if(/\s/.test(match.normalized[i])){
        if(flush())return true;
        span=null;
        continue;
      }
      const unit=match.sentenceUnits[i],n=nodes[unit.part];
      if(!n)continue;
      const ch=n.data[unit.start];
      if(/[\uDC00-\uDFFF]/.test(ch))continue;
      const len=/[\uD800-\uDBFF]/.test(ch)&&/[\uDC00-\uDFFF]/.test(n.data[unit.start+1]||"")?2:1;
      if(span&&span.part===unit.part&&span.end===unit.start)span.end=unit.start+len;
      else {
        if(flush())return true;
        span={...unit,end:unit.start+len};
      }
    }
    return flush();
  }
  const earlier=hasVisibleGlyph(0,match.first);
  const later=hasVisibleGlyph(match.last+1,match.sentenceUnits.length);
  if(earlier&&later)return "UNKNOWN:HOLE";
  return earlier?"AFTER":later?"BEFORE":"OFFSCREEN";

      })()
    """.trimIndent()

    // Readium extracts the sentence with its whitespace collapsed, leaving
    // out text nodes of only whitespace and invisible characters, so the
    // page's text is built the same way, keeping where each character
    // came from to build the range back out of it. A sentence that is not
    // found falls back to whether its block is on screen at all.
    private fun script(selector: String?, before: String, highlight: String): String = """
        (() => {
          const selector = ${selector?.let(JSONObject::quote) ?: "null"};
          let block = null;
          try { block = selector ? document.querySelector(selector) : null; } catch (e) {}
          const root = block || document.body;
          if (!root) return false;
          const onScreen = rects => Array.from(rects).some(rect =>
            rect.width > 0 && rect.height > 0 &&
            rect.right > 0 && rect.bottom > 0 &&
            rect.left < window.innerWidth && rect.top < window.innerHeight
          );
          const collapse = s => s.replace(/\s+/g, " ");
          const invisible = /[\u200b\u00ad]/;
          const visible = s => s.replace(/[\u200b\u00ad]/g, "");
          const walker = document.createTreeWalker(root, NodeFilter.SHOW_TEXT);
          let flat = "";
          const nodes = [];
          const offsets = [];
          let space = false;
          let node;
          while ((node = walker.nextNode())) {
            const data = node.data;
            if (!/\S/.test(data)) continue;
            for (let i = 0; i < data.length; i++) {
              if (invisible.test(data[i])) continue;
              const blank = /\s/.test(data[i]);
              if (blank && space) continue;
              flat += blank ? " " : data[i];
              nodes.push(node);
              offsets.push(i);
              space = blank;
            }
          }
          const quote = collapse(visible(${JSONObject.quote(highlight)})).trim();
          const before = collapse(visible(${JSONObject.quote(before)}));
          let start = -1;
          if (before.length > 0) {
            const found = flat.indexOf(before + quote);
            if (found >= 0) start = found + before.length;
          }
          if (start < 0) start = flat.indexOf(quote);
          if (start < 0 || quote.length === 0) {
            return block ? onScreen(block.getClientRects()) : false;
          }
          const end = start + quote.length - 1;
          const range = document.createRange();
          range.setStart(nodes[start], offsets[start]);
          range.setEnd(nodes[end], offsets[end] + 1);
          return onScreen(range.getClientRects());
        })()
    """.trimIndent()

    private const val CSS_SELECTOR = "cssSelector"
    private const val BEFORE_CHARS = 40
}
