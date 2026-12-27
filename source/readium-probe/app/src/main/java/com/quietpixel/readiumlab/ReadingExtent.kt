package com.quietpixel.readiumlab

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeTraversor
import org.jsoup.select.NodeVisitor
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.getOrElse
import java.io.ByteArrayInputStream
import java.net.URI
import java.text.BreakIterator
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.roundToInt

/** Estimated text progress, not page count or measured user speed. This index holds only numeric
 * counts and local authored anchor offsets. No text leaves, is persisted, or tracks reading time.
 * If a resource or a chapter boundary cannot be proven, withhold its estimate. */
internal class ReadingExtent private constructor(private val sections:List<Section>){
    data class Section(val href:String,val words:Int,val anchors:Map<String,Int>)
    data class Counts(val wordsRemaining:Int,val chapter:String?,val chapterWordsRemaining:Int?,val approximate:Boolean)
    private data class Place(val section:Int,val words:Int,val exact:Boolean)
    private val starts=IntArray(sections.size+1).also{out->for(i in sections.indices)out[i+1]=out[i]+sections[i].words}
    val totalWords:Int get()=starts.last()
    companion object{
        val speeds=listOf(180,240,300,360)
        const val DEFAULT_SPEED=240
        private const val RESOURCE_LIMIT=2*1024*1024
        private const val TOTAL_LIMIT=16*1024*1024
        private const val ANCHOR_LIMIT=4096
        private const val SECTION_LIMIT=2048
        private fun base(href:String)=href.substringBefore('#')
        private fun local(href:String):Boolean=runCatching{
            val uri=URI(href);!uri.isAbsolute&&uri.rawAuthority==null&&!href.startsWith("/")&&!href.contains("\\")
        }.getOrDefault(false)

        /** One uniquely recognized plain DOM fragment, not CFI, selector or other opaque locator data. */
        internal fun fragment(locator:Locator):String?{
            val href=locator.href.toString()
            val fromHref=runCatching{URI(href).fragment}.getOrNull()?.takeIf{it.isNotBlank()}
            val raw=locator.toJSON().optJSONObject("locations")?.optJSONArray("fragments")
            val fromLoc=if(raw?.length()==1)raw.optString(0).takeIf{it.isNotBlank()}else null
            if(raw!=null&&raw.length()>1)return null
            if(fromHref!=null&&fromLoc!=null&&fromHref!=fromLoc)return null
            return (fromHref?:fromLoc)?.takeIf{it.length<=256&&!it.startsWith("epubcfi(")&&!it.contains('\u0000')}
        }
        private fun hasFragment(locator:Locator):Boolean=locator.href.toString().contains('#')||
            (locator.toJSON().optJSONObject("locations")?.optJSONArray("fragments")?.length()?:0)>0

        internal fun parse(href:String,bytes:ByteArray):Section?{
            if(!local(href)||bytes.isEmpty()||bytes.size>RESOURCE_LIMIT)return null
            val doc=Jsoup.parse(ByteArrayInputStream(bytes),null,"")
            val body=doc.body()
            body.select("script,style,nav,aside,noscript,template,[hidden],[aria-hidden=true]").remove()
            body.select("[style]").filter{
                val css=it.attr("style").lowercase(Locale.ROOT).replace(Regex("\\s+"),"")
                css.contains("display:none")||css.contains("visibility:hidden")
            }.forEach{it.remove()}
            body.getAllElements().filter{
                it.attr("epub:type").lowercase(Locale.ROOT).split(Regex("\\s+")).any{t->t in setOf("footnote","endnote","rearnote")}
            }.forEach{if(it!==body)it.remove()}
            val text=StringBuilder()
            val locations=HashMap<String,Int>()
            val duplicates=HashSet<String>()
            NodeTraversor.traverse(object:NodeVisitor{
                override fun head(node:Node,depth:Int){
                    when(node){
                        is Element->{
                            if(node.tag().isBlock||node.normalName()=="br")text.append(' ')
                            val id=node.id()
                            if(id.isNotBlank()&&id.length<=256&&locations.size+duplicates.size<ANCHOR_LIMIT){
                                if(id in locations){locations.remove(id);duplicates.add(id)}
                                else if(id !in duplicates)locations[id]=text.length
                            }else if(id in locations){locations.remove(id);duplicates.add(id)}
                        }
                        is TextNode->text.append(node.wholeText)
                    }
                }
                override fun tail(node:Node,depth:Int){
                    if(node is Element&&(node.tag().isBlock||node.normalName()=="br"))text.append(' ')
                }
            },body)
            if(text.length>RESOURCE_LIMIT)return null
            val content=text.toString()
            val walker=BreakIterator.getWordInstance(Locale.ROOT);walker.setText(content)
            val pending=locations.entries.sortedBy{it.value}
            val offsets=HashMap<String,Int>()
            var anchorIndex=0;var count=0;var begin=walker.first();var end=walker.next()
            while(end!=BreakIterator.DONE){
                while(anchorIndex<pending.size&&pending[anchorIndex].value<=begin){
                    offsets[pending[anchorIndex].key]=count;anchorIndex++
                }
                var i=begin;var word=false
                while(i<end){
                    val cp=content.codePointAt(i)
                    if(Character.isLetterOrDigit(cp)){word=true;break}
                    i+=Character.charCount(cp)
                }
                if(word)count++
                begin=end;end=walker.next()
            }
            while(anchorIndex<pending.size){offsets[pending[anchorIndex].key]=count;anchorIndex++}
            return Section(base(href),count,offsets)
        }
        suspend fun read(pub:Publication):ReadingExtent?{
            val resources=pub.readingOrder
            if(resources.isEmpty()||resources.size>SECTION_LIMIT)return null
            val result=mutableListOf<Section>();var used=0L
            for(link in resources){
                currentCoroutineContext().ensureActive()
                val href=base(link.href.toString())
                if(!local(href)||result.any{it.href==href})return null
                val type=link.mediaType?.toString()?.substringBefore(';').orEmpty()
                if(type.startsWith("image/")){result.add(Section(href,0,emptyMap()));continue}
                if(type !in setOf("application/xhtml+xml","text/html"))return null
                val resource=pub.get(link)?:return null
                val parsed=try{
                    val length=resource.length().getOrElse{return null}
                    if(length !in 1L..RESOURCE_LIMIT.toLong()||used+length>TOTAL_LIMIT)return null
                    val bytes=resource.read().getOrElse{return null}
                    if(bytes.size.toLong()!=length)return null
                    used+=length
                    parse(href,bytes)?:return null
                }finally{resource.close()}
                result.add(parsed)
            }
            return ReadingExtent(result).takeIf{it.totalWords>0}
        }
        internal fun fromSections(sections:List<Section>)=ReadingExtent(sections)
        fun time(words:Int,wpm:Int):String{
            require(words>=0&&wpm in speeds)
            val minutes=ceil(words.toDouble()/wpm).toInt()
            return when{
                minutes==0->"0 min"
                minutes<60->"${minutes} min"
                else->"${minutes/60}h ${minutes%60}m"
            }
        }
    }
    private fun place(locator:Locator,anchorOnly:Boolean=false):Place?{
        val href=base(locator.href.toString())
        val section=sections.indexOfFirst{it.href==href}
        if(section<0)return null
        val part=sections[section]
        if(hasFragment(locator)){
            val pos=fragment(locator)?.let{part.anchors[it]}
            if(pos!=null)return Place(section,pos,true)
            if(anchorOnly)return null
        }else if(anchorOnly)return Place(section,0,true)
        val progress=locator.locations.progression?.takeIf{it.isFinite()&&it in 0.0..1.0}?:return null
        return Place(section,(part.words*progress).roundToInt().coerceIn(0,part.words),false)
    }
    private fun absolute(place:Place)=starts[place.section]+place.words
    fun remaining(cursor:Locator?,catalog:ChapterCatalog.Contents):Counts?{
        val pos=cursor?.let{place(it)}?:return null
        val here=absolute(pos)
        val book=(totalWords-here).coerceAtLeast(0)
        // Every authored boundary must resolve to a unique, increasing source offset.
        // If the chapter a user occupies has a mid-resource boundary and only approximate
        // Readium progression is known, report book-only instead of guessing the chapter.
        val chapters=catalog.entries.map{entry->place(entry.locator,true)?.let{absolute(it)}}
        if(chapters.isEmpty()||chapters.any{it==null})return Counts(book,null,null,true)
        val boundaries=chapters.filterNotNull()
        if(boundaries.zipWithNext().any{(a,b)->a>=b})return Counts(book,null,null,true)
        val current=boundaries.indexOfLast{it<=here}
        if(current<0)return Counts(book,null,null,true)
        val lower=boundaries[current]
        val upper=boundaries.getOrNull(current+1)?:totalWords
        if(upper<here||(!pos.exact&&(starts[pos.section]<lower||starts[pos.section+1]>upper)))return Counts(book,null,null,true)
        return Counts(book,catalog.entries[current].label,(upper-here).coerceAtLeast(0),true)
    }
}
