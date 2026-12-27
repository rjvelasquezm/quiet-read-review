package com.quietpixel.readiumlab

import org.jsoup.Jsoup
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.getOrElse
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayInputStream

/** Conservative canonical text map for re-entry and provenance. Positions are UTF-16 offsets
 * in normalized, extracted source paragraphs, not guessed from percentage or page number.
 * AI evidence remains single-paragraph; ordinary annotations support verified multi-paragraph ranges.
 * If matching fails (duplicate, image, unsupported markup, unavailable text), return null.
 */
internal object SourceResolver {
    data class Span(val bookId:String,val spine:Int,val paragraph:Int,val start:Int,val end:Int,val exactText:String,val endParagraph:Int=paragraph)
    data class Prior(val before:Span,val cursor:Span)
    private const val MAX_BODY=2*1024*1024L
    private val whitespace=Regex("[\\s\\u00A0\\u2007\\u202F]+")
    private fun normalize(value:String)=value.replace(whitespace," ").trim()
    internal fun paragraphs(bytes:ByteArray):List<String>{
        if(bytes.size>MAX_BODY)return emptyList()
        val document=Jsoup.parse(ByteArrayInputStream(bytes),null,"")
        document.select("script,style,nav,aside,noscript,template,[hidden],[aria-hidden=true]").remove()
        // CSS-hidden and explicitly tagged note/reference material are not useful as reading evidence.
        document.select("[style]").filter{
            val s=it.attr("style").lowercase().replace(Regex("\\s+"),"")
            s.contains("display:none")||s.contains("visibility:hidden")
        }.forEach{it.remove()}
        document.getAllElements().filter{
            val t=it.attr("epub:type").lowercase().split(Regex("\\s+"))
            t.any{v->v in setOf("footnote","endnote","rearnote","noteref")}
        }.forEach{it.remove()}
        val candidates=document.body().select("p,li,blockquote,h1,h2,h3,h4,h5,h6,pre")
        return candidates.filter{el->el.select("p,li,blockquote,h1,h2,h3,h4,h5,h6,pre").none{it!==el}}
            .map{normalize(it.text())}.filter{it.isNotBlank()}
    }
    internal fun match(bookId:String,spine:Int,paras:List<String>,highlight:String?,before:String?,after:String?):Span?{
        if(!bookId.matches(Regex("[a-f0-9]{64}"))||spine<0)return null
        val needle=highlight?.let(::normalize)?.takeIf{it.isNotBlank()&&it.length<=5000}?:return null
        val previous=before?.let(::normalize).orEmpty()
        val following=after?.let(::normalize).orEmpty()
        val candidates=mutableListOf<Span>()
        paras.forEachIndexed{i,p->
            var from=0
            while(from<=p.length-needle.length){
                val offset=p.indexOf(needle,from)
                if(offset<0)break
                val end=offset+needle.length
                candidates.add(Span(bookId,spine,i,offset,end,p.substring(offset,end)))
                if(candidates.size>100)return null
                from=offset+1
            }
        }
        if(candidates.size==1)return candidates.single()
        // Context is only used to distinguish repetitions; never passed to an AI.
        val filtered=candidates.filter{s->
            val p=paras[s.paragraph]
            val prefix=p.substring(0,s.start).trimEnd()
            val suffix=p.substring(s.end).trimStart()
            val beforeAvailable=minOf(previous.length,prefix.length)>=12
            val afterAvailable=minOf(following.length,suffix.length)>=12
            val beforeFits=beforeAvailable&&(prefix.endsWith(previous)||previous.endsWith(prefix))
            val afterFits=afterAvailable&&(suffix.startsWith(following)||following.startsWith(suffix))
            (beforeFits||afterFits)&&(!beforeAvailable||beforeFits)&&(!afterAvailable||afterFits)
        }
        return filtered.singleOrNull()
    }
    /** Conventional reading marks only. Normalize selected whitespace, but preserve verified paragraph
     * boundaries in the stored quote. Search both single- and cross-paragraph matches together;
     * never choose the first occurrence or silently guess between repetitions. */
    internal fun matchRange(bookId:String,spine:Int,paras:List<String>,highlight:String?,before:String?,after:String?):Span?{
        if(!bookId.matches(Regex("[a-f0-9]{64}"))||spine<0||paras.isEmpty()||paras.size>MAX_BODY)return null
        val needle=highlight?.let(::normalize)?.takeIf{it.isNotBlank()&&it.length<=5000}?:return null
        val starts=IntArray(paras.size)
        val text=StringBuilder()
        for((i,p) in paras.withIndex()){
            if(i>0)text.append(' ')
            starts[i]=text.length;text.append(p)
            if(text.length>MAX_BODY)return null
        }
        val flat=text.toString()
        val previous=before?.let(::normalize).orEmpty()
        val following=after?.let(::normalize).orEmpty()
        data class Candidate(val span:Span,val first:Int,val last:Int)
        val hits=mutableListOf<Candidate>()
        fun index(offset:Int):Int{
            val found=starts.binarySearch(offset)
            return if(found>=0)found else -found-2
        }
        var from=0
        while(from<=flat.length-needle.length){
            val first=flat.indexOf(needle,from)
            if(first<0)break
            val last=first+needle.length
            val startP=index(first);val endP=index(last-1)
            if(startP<0||endP<startP||endP-startP>63)return null
            val start=first-starts[startP];val end=last-starts[endP]
            if(start !in 0 until paras[startP].length||end !in 1..paras[endP].length)return null
            if(start>0&&Character.isLowSurrogate(paras[startP][start])&&Character.isHighSurrogate(paras[startP][start-1]))return null
            if(end<paras[endP].length&&Character.isHighSurrogate(paras[endP][end-1])&&Character.isLowSurrogate(paras[endP][end]))return null
            val quote=if(startP==endP)paras[startP].substring(start,end)else buildString{
                append(paras[startP].substring(start));append('\n')
                for(i in startP+1 until endP){append(paras[i]);append('\n')}
                append(paras[endP].substring(0,end))
            }
            hits.add(Candidate(Span(bookId,spine,startP,start,end,quote,endP),first,last))
            if(hits.size>100)return null
            from=first+1
        }
        if(hits.size==1)return hits.single().span
        return hits.filter{hit->
            // At most the length of supplied context (bounded at 5,000 chars).
            val prefix=flat.substring((hit.first-previous.length.coerceAtMost(5000)).coerceAtLeast(0),hit.first).trimEnd()
            val suffix=flat.substring(hit.last,(hit.last+following.length.coerceAtMost(5000)).coerceAtMost(flat.length)).trimStart()
            val b=minOf(previous.length,prefix.length)>=12
            val a=minOf(following.length,suffix.length)>=12
            val bf=b&&(prefix.endsWith(previous)||previous.endsWith(prefix))
            val af=a&&(suffix.startsWith(following)||following.startsWith(suffix))
            (bf||af)&&(!b||bf)&&(!a||af)
        }.singleOrNull()?.span
    }
    internal fun isBefore(earlier:Span,current:Span):Boolean{
        if(earlier.bookId!=current.bookId)return false
        val a=EvidenceLedger.Position(earlier.spine,earlier.endParagraph,earlier.end)
        val b=EvidenceLedger.Position(current.spine,current.paragraph,current.start)
        return a.compareTo(b)<=0
    }
    internal fun prior(paras:List<String>,cursor:Span,maxChars:Int=320):Prior?{
        if(maxChars !in 40..1000||cursor.paragraph !in paras.indices||cursor.endParagraph!=cursor.paragraph)return null
        val current=paras[cursor.paragraph]
        if(cursor.start !in 0..current.length||cursor.end !in cursor.start..current.length||
            current.substring(cursor.start,cursor.end)!=cursor.exactText)return null
        // A prior excerpt ends strictly before the saved highlight, never at its end or later.
        val i=if(cursor.start>0)cursor.paragraph else cursor.paragraph-1
        if(i<0)return null
        val stop=if(i==cursor.paragraph)cursor.start else paras[i].length
        val source=paras[i]
        var start=(stop-maxChars).coerceAtLeast(0)
        if(start>0){
            val wordBoundary=source.indexOf(' ',start)
            if(wordBoundary in start until stop-1)start=wordBoundary+1
        }
        if(start>0&&start<stop&&Character.isLowSurrogate(source[start])&&Character.isHighSurrogate(source[start-1]))start++
        while(start<stop&&source[start].isWhitespace())start++
        var end=stop
        while(end>start&&source[end-1].isWhitespace())end--
        if(end-start<12)return null
        return Prior(Span(cursor.bookId,cursor.spine,i,start,end,source.substring(start,end)),cursor)
    }
    private suspend fun resolve(bookId:String,publication:Publication,locator:Locator,range:Boolean=false):Pair<List<String>,Span>?=withContext(Dispatchers.IO){
        val href=locator.href.toString().substringBefore('#')
        val order=publication.readingOrder
        val spine=order.indexOfFirst{it.href.toString().substringBefore('#')==href}
        if(spine<0||locator.text.highlight.isNullOrBlank())return@withContext null
        val res=publication.get(order[spine])?:return@withContext null
        try{
            val length=res.length().getOrElse{return@withContext null}
            if(length<1||length>MAX_BODY)return@withContext null
            val bytes=res.read().getOrElse{return@withContext null}
            if(bytes.size.toLong()!=length)return@withContext null
            val paras=paragraphs(bytes)
            val cursor=(if(range)matchRange(bookId,spine,paras,locator.text.highlight,locator.text.before,locator.text.after)
                else match(bookId,spine,paras,locator.text.highlight,locator.text.before,locator.text.after)) ?:return@withContext null
            paras to cursor
        }finally{res.close()}
    }
    /** Reconstruct from receipts tied to this immutable edition; parse a spine resource once per batch. */
    suspend fun reconstructMany(bookId:String,publication:Publication,receipts:List<EvidenceLedger.Receipt>):List<EvidenceLedger.Evidence> =withContext(Dispatchers.IO){
        if(receipts.size>EvidenceLedger.MAX_RECORDS)return@withContext emptyList()
        val verified=HashMap<EvidenceLedger.Receipt,EvidenceLedger.Evidence>()
        for((spine,group) in receipts.filter{it.book()==bookId}.groupBy{it.start().spine()}){
            val link=publication.readingOrder.getOrNull(spine)?:continue
            val resource=publication.get(link)?:continue
            val paras=try{
                val length=resource.length().getOrElse{-1L}
                if(length<1||length>MAX_BODY)continue
                val bytes=resource.read().getOrElse{byteArrayOf()}
                if(bytes.size.toLong()!=length)continue
                paragraphs(bytes)
            }finally{resource.close()}
            for(receipt in group){
                val paragraph=paras.getOrNull(receipt.start().paragraph())?:continue
                val start=receipt.start().offset();val end=receipt.end().offset()
                if(start !in 0..paragraph.length||end !in start..paragraph.length)continue
                val quote=paragraph.substring(start,end)
                if(receipt.verifies(quote))verified[receipt]=EvidenceLedger.Evidence(receipt,quote)
            }
        }
        receipts.mapNotNull{verified[it]}
    }
    suspend fun reconstruct(bookId:String,publication:Publication,receipt:EvidenceLedger.Receipt):EvidenceLedger.Evidence?=
        reconstructMany(bookId,publication,listOf(receipt)).singleOrNull()
    suspend fun preceding(bookId:String,publication:Publication,locator:Locator):Prior?{
        val resolved=resolve(bookId,publication,locator)?:return null
        return prior(resolved.first,resolved.second)
    }
    suspend fun selectedRange(bookId:String,publication:Publication,locator:Locator):Span?=resolve(bookId,publication,locator,true)?.second
    suspend fun selected(bookId:String,publication:Publication,locator:Locator):Span?=resolve(bookId,publication,locator)?.second
}
