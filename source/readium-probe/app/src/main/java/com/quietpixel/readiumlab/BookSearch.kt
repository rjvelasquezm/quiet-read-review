package com.quietpixel.readiumlab

import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.search.SearchService
import org.readium.r2.shared.publication.services.search.search
import org.readium.r2.shared.publication.services.search.isSearchable

/** Bounded, literal, local publication search. Never consults an external service. */
@OptIn(ExperimentalReadiumApi::class)
internal object BookSearch {
    const val LIMIT=150
    data class Hit(val locator:Locator,val section:String,val excerpt:String)
    data class Result(val hits:List<Hit>,val truncated:Boolean)
    suspend fun find(pub:Publication,query:String,limit:Int=LIMIT):Result {
        val term=query.trim()
        require(term.length in 1..120 && limit in 1..LIMIT)
        check(pub.isSearchable){"Search unavailable for this book."}
        val spine=pub.readingOrder.map{it.href.toString().substringBefore('#')}
        val iterator=checkNotNull(pub.search(term,SearchService.Options(caseSensitive=false,diacriticSensitive=false,
            wholeWord=false,exact=true,regularExpression=false))){"Search unavailable for this book."}
        val hits=mutableListOf<Hit>()
        try {
            while(true){
                currentCoroutineContext().ensureActive()
                val next=iterator.next()
                check(!next.isFailure){"Could not search the publication."}
                val page=next.getOrNull()?:break
                for(l in page.locators){
                    val index=spine.indexOf(l.href.toString().substringBefore('#'))
                    val matched=l.text.highlight?.takeIf{it.isNotBlank()}
                    if(index<0||matched==null)continue
                    if(hits.size==limit)return Result(hits.toList(),true)
                    val chapter=pub.readingOrder[index].title?.takeIf{it.isNotBlank()}?:l.title?.takeIf{it.isNotBlank()}?:"Section ${index+1}"
                    val excerpt=(l.text.before.orEmpty().takeLast(90)+matched.take(120)+l.text.after.orEmpty().take(90)).trim()
                    hits.add(Hit(l,chapter,excerpt))
                }
            }
            return Result(hits.toList(),false)
        } finally { iterator.close() }
    }
}

/** A detour has one stable origin, which successive jumps do not replace. */
internal class ReadingDetour {
    private var origin:Pair<String,Locator>?=null
    fun target(id:String)=origin?.takeIf{it.first==id}?.second
    fun remember(id:String,locator:Locator?){if(target(id)==null&&locator!=null)origin=id to locator}
    fun clear(){origin=null}
}
