package com.quietpixel.readiumlab

import android.app.AlertDialog
import android.content.Context
import android.graphics.Typeface
import android.text.Html
import android.widget.TextView
import org.jsoup.Jsoup

/** Plain native note preview. HTML is not rendered in a WebView, no links/images/scripts execute,
 * and any local note jump is an explicit separate action. */
internal object AuthorNote{
    private const val RAW_LIMIT=64_000
    private const val TEXT_LIMIT=16_000
    data class Preview(val text:String,val truncated:Boolean)
    fun preview(html:String):Preview?{
        if(html.isBlank())return null
        val raw=html.take(RAW_LIMIT).let{if(it.isNotEmpty()&&Character.isHighSurrogate(it.last()))it.dropLast(1)else it}
        val doc=Jsoup.parseBodyFragment(raw)
        doc.select("script,style,iframe,object,embed,template,img,svg,video,audio,[hidden],[aria-hidden=true]").remove()
        val plain=Html.fromHtml(doc.body().html(),Html.FROM_HTML_MODE_COMPACT).toString().replace('\uFFFC',' ').trim()
        if(plain.isBlank())return null
        val cut=plain.take(TEXT_LIMIT).let{if(it.isNotEmpty()&&Character.isHighSurrogate(it.last()))it.dropLast(1)else it}
        val truncated=html.length>RAW_LIMIT||plain.length>TEXT_LIMIT
        return Preview(cut,truncated)
    }
    fun show(context:Context,paper:ReaderStyle.Paper,preview:Preview,go:(()->Unit)?=null):AlertDialog{
        val message=preview.text+if(preview.truncated)"\n\nNote preview truncated." else ""
        return QuietDialogs.builder(context,paper).setTitle("Author’s note")
            .setMessage(message).setPositiveButton("Back to text",null)
            .apply{if(go!=null)setNeutralButton("Go to note"){_,_->go()}}
            .create().also{dialog->
                dialog.show()
                dialog.findViewById<TextView>(android.R.id.message)?.let{
                    it.typeface=Typeface.create("serif",Typeface.NORMAL)
                    it.setTextSize(17f);it.setLineSpacing(3*context.resources.displayMetrics.density,1f)
                }
            }
    }
}
