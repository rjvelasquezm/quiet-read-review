package com.quietpixel.readiumlab

import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import java.net.URI

/** Author's ordered local EPUB navigation, never generated chapter names or external URLs. */
@OptIn(ExperimentalReadiumApi::class)
internal object ChapterCatalog {
    data class Entry(val label:String,val depth:Int,val locator:Locator)
    data class Contents(val entries:List<Entry>,val authored:Boolean,val spine:List<String> = emptyList())
    private fun base(href:String)=href.substringBefore('#')
    private fun local(href:String):Boolean=runCatching{
        val u=URI(href)
        !u.isAbsolute&&u.rawAuthority==null&&!href.startsWith("/")&&!href.startsWith("\\")&&!href.contains("\\")
    }.getOrDefault(false)
    private fun key(l:Locator):String{
        // The exact authored fragment remains in the locator, including same-document subsections.
        val fragments=l.toJSON().optJSONObject("locations")?.optJSONArray("fragments")?.toString().orEmpty()
        return l.href.toString()+"|"+fragments
    }
    fun read(pub:Publication,authoredLinks:List<Link> = pub.tableOfContents):Contents{
        val orderedSpine=pub.readingOrder.map{base(it.href.toString())}
        val spine=orderedSpine.toSet()
        fun entry(link:Link,depth:Int,label:String):Entry?{
            val href=link.href.toString()
            if(!local(href)||base(href)!in spine)return null
            val l=pub.locatorFromLink(link)?:return null
            if(!local(l.href.toString())||base(l.href.toString())!in spine)return null
            return Entry(label.trim().take(240).ifBlank{"Section"},depth.coerceIn(0,8),l)
        }
        val authored=mutableListOf<Entry>()
        val stack=ArrayDeque<Pair<Link,Int>>()
        authoredLinks.asReversed().forEach{stack.addLast(it to 0)}
        var inspected=0
        while(stack.isNotEmpty()&&inspected++<10000&&authored.size<2048){
            val (link,depth)=stack.removeLast()
            val label=link.title?.takeIf{it.isNotBlank()}
            if(label!=null)entry(link,depth,label)?.let{authored.add(it)}
            if(depth<32)link.children.asReversed().forEach{stack.addLast(it to depth+1)}
        }
        if(authored.isNotEmpty())return Contents(authored,true,orderedSpine)
        val fallback=pub.readingOrder.take(2048).mapIndexedNotNull{i,link->entry(link,0,link.title?.takeIf{it.isNotBlank()}?:"Section "+(i+1))}
        return Contents(fallback,false,orderedSpine)
    }
    /** Exact fragment first; otherwise only mark a unique reading-order section current. */
    fun current(contents:Contents,cursor:Locator?):Int{
        if(cursor==null)return -1
        val exact=contents.entries.indexOfFirst{key(it.locator)==key(cursor)}
        if(exact>=0)return exact
        val candidates=contents.entries.indices.filter{base(contents.entries[it].locator.href.toString())==base(cursor.href.toString())}
        return candidates.singleOrNull()?:-1
    }
    fun adjacent(contents:Contents,cursor:Locator?,delta:Int):Entry?{
        if(delta !in listOf(-1,1))return null
        val exact=current(contents,cursor)
        if(exact>=0)return contents.entries.getOrNull(exact+delta)
        if(cursor==null)return if(delta>0)contents.entries.firstOrNull() else null
        val same=contents.entries.indices.filter{base(contents.entries[it].locator.href.toString())==base(cursor.href.toString())}
        // Ambiguous fragments: skip the whole current spine item, not an invented position.
        val index=if(delta>0)same.lastOrNull() else same.firstOrNull()
        if(index!=null)return contents.entries.getOrNull(index+delta)
        // Covers, copyright pages and other front/back matter may be absent from the authored TOC.
        // Resolve the nearest authored chapter by actual EPUB spine order.
        val here=contents.spine.indexOf(base(cursor.href.toString()))
        if(here<0)return null
        val candidates=contents.entries.mapNotNull{e->
            val i=contents.spine.indexOf(base(e.locator.href.toString()))
            if(i<0||delta>0&&i<=here||delta<0&&i>=here)null else e to i
        }
        return if(delta>0)candidates.minByOrNull{it.second}?.first else candidates.maxByOrNull{it.second}?.first
    }
}
