package com.quietpixel.readiumlab

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.jsoup.Jsoup
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.util.getOrElse
import java.io.ByteArrayInputStream
import java.net.URI

/** Only actual local reading-order resources; no external navigation or guessed anchors.
 * Readium's callback normally already resolves the publisher's URL. A fragment-only callback
 * can be resolved against the exact current reading-order resource, never a guessed base. */
internal object InternalLinkRoute{
    private const val RESOURCE_LIMIT=2*1024*1024L
    data class Candidate(val resource:Link,val linked:Link,val fragment:String?)
    private fun relative(value:String):URI?=runCatching{
        val uri=URI(value)
        require(value.length<=4096&&!uri.isAbsolute&&uri.rawAuthority==null&&uri.rawQuery==null&&
            !value.startsWith("/")&&!value.startsWith("\\")&&!value.contains("\\"))
        require(uri.path?.split('/')?.none{it=="."||it==".."||it.contains('\\')||it.contains('\u0000')}!=false)
        uri
    }.getOrNull()
    fun candidate(publication:Publication,link:Link,cursor:Locator?):Candidate?{
        val target=relative(link.href.toString())?:return null
        val base=target.rawPath.takeIf{!it.isNullOrBlank()}
            ?:cursor?.href?.toString()?.substringBefore('#')?.takeIf{target.rawFragment!=null}?:return null
        val resource=publication.readingOrder.singleOrNull{it.href.toString().substringBefore('#')==base}?:return null
        val fragment=target.fragment?.takeIf{it.isNotBlank()}
        if(target.rawFragment!=null&&fragment==null)return null
        if(fragment!=null&&(fragment.length>256||fragment.startsWith("epubcfi(")||fragment.contains('\u0000')))return null
        val href=base+(target.rawFragment?.let{"#"+it}?: "")
        val type=resource.mediaType?.toString()
        val linked=Link.fromJSON(JSONObject().put("href",href).apply{if(type!=null)put("type",type)})?:return null
        return Candidate(resource,linked,fragment)
    }
    suspend fun verify(publication:Publication,candidate:Candidate):Locator?=withContext(Dispatchers.IO){
        val base=candidate.resource.href.toString().substringBefore('#')
        if(publication.readingOrder.singleOrNull{it.href.toString().substringBefore('#')==base}!=candidate.resource)return@withContext null
        val locator=publication.locatorFromLink(candidate.linked)?:return@withContext null
        if(locator.href.toString().substringBefore('#')!=base)return@withContext null
        val fragment=candidate.fragment?:return@withContext locator
        if(ReadingExtent.fragment(locator)!=fragment)return@withContext null
        val type=candidate.resource.mediaType?.toString()?.substringBefore(';')
        if(type !in listOf("application/xhtml+xml","text/html"))return@withContext null
        val res=publication.get(candidate.resource)?:return@withContext null
        try{
            val length=res.length().getOrElse{return@withContext null}
            if(length !in 1..RESOURCE_LIMIT)return@withContext null
            val bytes=res.read().getOrElse{return@withContext null}
            if(bytes.size.toLong()!=length)return@withContext null
            val doc=Jsoup.parse(ByteArrayInputStream(bytes),null,"")
            // No selectors from content; compare the authored literal ID/name, require uniqueness.
            val matches=doc.body().getAllElements().filter{it.id()==fragment||(it.normalName()=="a"&&it.attr("name")==fragment)}
            if(matches.size!=1)return@withContext null
            fun hidden(element:org.jsoup.nodes.Element):Boolean{
                val css=element.attr("style").lowercase(java.util.Locale.ROOT).replace(Regex("\\s+"),"")
                return element.hasAttr("hidden")||element.attr("aria-hidden").equals("true",true)||css.contains("display:none")||css.contains("visibility:hidden")
            }
            if(hidden(matches.single())||matches.single().parents().any(::hidden))return@withContext null
            locator
        }finally{res.close()}
    }
}
