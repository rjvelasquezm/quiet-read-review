package com.quietpixel.readiumlab

import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.widget.RemoteViews

/** The next sentence or two of the current book, on the home screen, one tap from that line.
 * Placing this widget is the choice to show book text there; removing it erases the stored words.
 * The plain "Continue reading" widget still shows nothing about any book. No background work. */
class NextLinesWidget:AppWidgetProvider(){
    override fun onEnabled(context:Context){NextLines.enable(context,true)}
    override fun onDisabled(context:Context){NextLines.enable(context,false)}
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){
        NextLines.enable(context,true)
        if(ids.isNotEmpty())manager.updateAppWidget(ids,NextLines.views(context))
    }
}
internal object NextLines{
    private fun prefs(context:Context)=context.getSharedPreferences("quiet-next-lines",Context.MODE_PRIVATE)
    fun enabled(context:Context)=prefs(context).getBoolean("enabled",false)
    fun enable(context:Context,on:Boolean)=prefs(context).edit().apply{if(on)putBoolean("enabled",true) else clear()}.apply()
    fun save(context:Context,bookId:String,text:String){
        if(enabled(context))prefs(context).edit().putString("book",bookId).putString("text",text.take(240)).apply()
    }
    fun text(context:Context):String?{
        val p=prefs(context);if(!p.getBoolean("enabled",false))return null
        val book=p.getString("book",null)?:return null
        return p.getString("text",null)?.takeIf{it.isNotBlank()&&book !in ShelfVisibility.hidden(context)}
    }
    fun views(context:Context)=RemoteViews(context.packageName,R.layout.quiet_next_lines_widget).apply{
        setTextViewText(R.id.next_lines,text(context)?:context.getString(R.string.continue_reading_label))
        setOnClickPendingIntent(R.id.continue_root,ContinueReadingPortal.widgetTap(context))
    }
    fun refresh(context:Context){
        if(!enabled(context))return
        runCatching{
            val manager=AppWidgetManager.getInstance(context)
            val ids=manager.getAppWidgetIds(ComponentName(context,NextLinesWidget::class.java))
            if(ids.isNotEmpty())manager.updateAppWidget(ids,views(context))
        }
    }
    /** From the reader's own tap; the launcher still asks. */
    fun request(context:Context)=runCatching{
        AppWidgetManager.getInstance(context).requestPinAppWidget(ComponentName(context,NextLinesWidget::class.java),null,null)
    }.getOrDefault(false)
}
