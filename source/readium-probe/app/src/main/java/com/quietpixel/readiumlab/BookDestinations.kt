package com.quietpixel.readiumlab

import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.epub.landmarks
import org.readium.r2.shared.publication.epub.pageList
import java.text.Normalizer
import java.util.Locale

/** Author-supplied local landmarks and page-list labels (not fabricated page numbers).
 * The final exact destination is independently checked against source on explicit selection. */
@OptIn(ExperimentalReadiumApi::class)
internal object BookDestinations{
    enum class Kind(val title:String){LANDMARK("Landmarks"),PAGE("Printed page labels")}
    data class Entry(val kind:Kind,val label:String,val candidate:InternalLinkRoute.Candidate)
    data class Catalog(val landmarks:List<Entry>,val pages:List<Entry>,val landmarksLimited:Boolean,val pagesLimited:Boolean){
        fun entries(kind:Kind)=if(kind==Kind.LANDMARK)landmarks else pages
        fun limited(kind:Kind)=if(kind==Kind.LANDMARK)landmarksLimited else pagesLimited
        fun isEmpty()=landmarks.isEmpty()&&pages.isEmpty()
    }
    private const val LANDMARK_LIMIT=128
    private const val PAGE_LIMIT=2048
    private const val SCAN_LIMIT=8192
    fun hasAuthored(pub:Publication)=pub.landmarks.isNotEmpty()||pub.pageList.isNotEmpty()
    fun read(pub:Publication):Catalog{
        fun collect(links:List<Link>,kind:Kind,limit:Int):Pair<List<Entry>,Boolean>{
            val rows=ArrayList<Entry>()
            val seen=HashSet<Pair<String,String>>()
            val queue=ArrayDeque<Pair<Link,Int>>()
            links.take(SCAN_LIMIT).asReversed().forEach{queue.addLast(it to 0)}
            var scanned=0
            var truncated=links.size>SCAN_LIMIT
            while(queue.isNotEmpty()&&scanned<SCAN_LIMIT&&rows.size<limit){
                val (link,depth)=queue.removeLast();scanned++
                val label=link.title?.trim()?.take(160)
                if(!label.isNullOrBlank()){
                    val target=InternalLinkRoute.candidate(pub,link,null)
                    if(target!=null&&seen.add(label to target.linked.href.toString()))
                        rows.add(Entry(kind,label,target))
                }
                if(depth<16){
                    val capacity=(SCAN_LIMIT-queue.size).coerceAtLeast(0)
                    if(link.children.size>capacity)truncated=true
                    link.children.take(capacity).asReversed().forEach{queue.addLast(it to depth+1)}
                }else if(link.children.isNotEmpty())truncated=true
            }
            return rows.toList() to (queue.isNotEmpty()||truncated)
        }
        val a=collect(pub.landmarks,Kind.LANDMARK,LANDMARK_LIMIT)
        val b=collect(pub.pageList,Kind.PAGE,PAGE_LIMIT)
        return Catalog(a.first,b.first,a.second,b.second)
    }
    private fun normalize(value:String)=Normalizer.normalize(value,Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT).trim()
    fun matching(entries:List<Entry>,query:String):List<Entry>{
        val parts=normalize(query.take(120)).split(Regex("\\s+")).filter{it.isNotEmpty()}
        if(parts.isEmpty())return entries
        return entries.filter{entry->val label=normalize(entry.label);parts.all{it in label}}
    }
    suspend fun verify(pub:Publication,entry:Entry):Locator?=InternalLinkRoute.verify(pub,entry.candidate)
}
