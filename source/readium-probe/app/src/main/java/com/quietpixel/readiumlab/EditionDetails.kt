package com.quietpixel.readiumlab

import android.app.AlertDialog
import android.content.ClipboardManager
import android.content.ClipData
import android.content.Context
import android.text.format.Formatter
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Publication
import java.text.DateFormat
import java.util.Date
import java.util.Locale

/** Author/publisher metadata from the exact local EPUB, never guessed from its filename or fetched
 * from a public catalog. File fingerprint and size refer to the immutable local copy. */
@OptIn(ExperimentalReadiumApi::class)
internal object EditionDetails{
    data class Info(val id:String,val title:String,val authors:String,val publishers:String,
                    val languages:List<String>,val published:String?,val identifier:String?,
                    val declaredPages:Int?,val sections:Int,val sizeBytes:Long,val importedAt:Long,val sample:Boolean)
    private fun clean(value:String?,limit:Int=500):String?=value?.replace(Regex("[\\p{Cc}\\p{Cf}]+")," ")?.trim()?.take(limit)?.takeIf{it.isNotBlank()}
    private fun names(values:List<String>)=values.mapNotNull{clean(it,120)}.distinct().joinToString(", ").take(500)
    fun read(book:FixtureStore.Book,pub:Publication):Info{
        val metadata=pub.metadata
        return Info(book.id,clean(metadata.title)?:clean(book.title)?:"Untitled EPUB",
            names(metadata.authors.map{it.name}),names(metadata.publishers.map{it.name}),
            metadata.languages.mapNotNull{clean(it,64)}.distinct().take(12),
            clean(metadata.published?.toString(),64),clean(metadata.identifier,200),
            metadata.numberOfPages?.takeIf{it>0},pub.readingOrder.size,book.file.length().coerceAtLeast(0),book.importedAt,book.sample)
    }
    fun message(context:Context,info:Info):String{
        val language=info.languages.joinToString(", "){code->
            val display=runCatching{Locale.forLanguageTag(code).getDisplayLanguage(Locale.getDefault())}.getOrDefault("")
            if(display.isNotBlank()&&!display.equals(code,true))"$display ($code)"else code
        }.ifBlank{"Not specified"}
        return listOfNotNull(
            "Author: "+info.authors.ifBlank{"Not specified"},
            "Language: "+language,
            "Publisher: "+info.publishers.ifBlank{"Not specified"},
            info.published?.let{"Published (metadata): $it"},
            info.identifier?.let{"Publication identifier: $it"},
            "Format: EPUB (local copy)",
            "Reading sections: ${info.sections}",
            info.declaredPages?.let{"Publisher-declared pages: $it"},
            "Local file: "+Formatter.formatShortFileSize(context,info.sizeBytes)+" (${info.sizeBytes} bytes)",
            if(info.sample)"Bundled sample"else info.importedAt.takeIf{it>0}?.let{"Imported on this device: "+DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(it))},
            "Edition ID: ${info.id.take(12)}…"
        ).joinToString("\n\n")
    }
    fun show(context:Context,paper:ReaderStyle.Paper,info:Info):AlertDialog=
        QuietDialogs.builder(context,paper).setTitle(info.title.take(120)).setMessage(message(context,info))
            .setPositiveButton("Close",null)
            .setNeutralButton("Copy edition ID"){_,_->
                (context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)
                    ?.setPrimaryClip(ClipData.newPlainText("EPUB edition ID",info.id))
            }.create().also{it.show()}
}
