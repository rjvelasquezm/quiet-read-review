package com.quietpixel.readiumlab

import android.content.Intent
import android.net.Uri

/** Only explicitly shared, MIME-scoped content URIs. Never interpret arbitrary links, paths,
 * embedded intents, or remote URLs as a book. The caller confirms before reading/copying. */
internal object SharedEpub{
    const val TYPE="application/epub+zip"
    fun isShare(intent:Intent)=intent.action in setOf(Intent.ACTION_VIEW,Intent.ACTION_SEND,Intent.ACTION_SEND_MULTIPLE)
    fun uris(intent:Intent):List<Uri>{
        if(!isShare(intent)||intent.type!=TYPE)return emptyList()
        return try{
            val values:List<Uri?> =when(intent.action){
                Intent.ACTION_VIEW->listOfNotNull(intent.data)
                Intent.ACTION_SEND->listOfNotNull(intent.getParcelableExtra(Intent.EXTRA_STREAM,Uri::class.java)?:intent.clipData?.takeIf{it.itemCount==1}?.getItemAt(0)?.uri)
                Intent.ACTION_SEND_MULTIPLE->intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM,Uri::class.java)?.toList()
                    ?:intent.clipData?.takeIf{it.itemCount in 1..20}?.let{clip->(0 until clip.itemCount).map{clip.getItemAt(it).uri}}.orEmpty()
                else->emptyList()
            }
            if(values.size !in 1..20||values.any{it==null||it.scheme!="content"||it.authority.isNullOrBlank()})emptyList()
            else values.filterNotNull().distinct()
        }catch(e:RuntimeException){emptyList()}
    }
}
