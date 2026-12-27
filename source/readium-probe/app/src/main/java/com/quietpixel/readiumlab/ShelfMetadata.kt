package com.quietpixel.readiumlab

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import kotlinx.coroutines.CancellationException
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Publication
import java.net.URI

/** Authored metadata and a bounded local thumbnail, not a scrape or an AI-generated cover. */
@OptIn(ExperimentalReadiumApi::class)
internal object ShelfMetadata {
    data class Detail(val author:String,val cover:Bitmap?)
    suspend fun read(pub:Publication):Detail{
        val author=pub.metadata.authors.map{it.name.trim()}.filter{it.isNotBlank()}.distinct().joinToString(", ").take(500)
        val link=pub.linkWithRel("cover")?:pub.resources.firstOrNull{"cover" in it.rels}
        val cover=try{if(link==null)null else {
            val href=runCatching{URI(link.href.toString())}.getOrNull()
            if(href==null||href.isAbsolute||href.rawAuthority!=null||href.toString().startsWith("//"))null
            else if(link.mediaType?.toString()?.substringBefore(';') !in setOf("image/png","image/jpeg","image/webp","image/gif"))null
            else {
                val resource=pub.get(link)
                if(resource==null)null else try{
                    val size=resource.length().getOrNull()
                    if(size==null||size !in 1..(8L*1024*1024))null else {
                        val bytes=resource.read(0L..(size-1)).getOrNull()
                        if(bytes==null||bytes.size.toLong()!=size)null else thumbnail(bytes)
                    }
                }finally{resource.close()}
            }
        }
        }catch(e:CancellationException){throw e}catch(e:Exception){null}
        return Detail(author,cover)
    }
    fun thumbnail(bytes:ByteArray):Bitmap?{
        if(bytes.isEmpty()||bytes.size>8*1024*1024)return null
        val bounds=BitmapFactory.Options().apply{inJustDecodeBounds=true}
        BitmapFactory.decodeByteArray(bytes,0,bytes.size,bounds)
        if(bounds.outWidth !in 1..16384||bounds.outHeight !in 1..16384)return null
        var sample=1
        while((maxOf(bounds.outWidth,bounds.outHeight)+sample-1)/sample>320)sample*=2
        return BitmapFactory.decodeByteArray(bytes,0,bytes.size,BitmapFactory.Options().apply{inSampleSize=sample;inPreferredConfig=Bitmap.Config.RGB_565})
    }
}
