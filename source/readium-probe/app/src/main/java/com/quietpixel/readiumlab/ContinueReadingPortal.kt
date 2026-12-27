package com.quietpixel.readiumlab

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ShortcutInfo
import android.content.pm.ShortcutManager
import android.graphics.drawable.Icon
import android.widget.RemoteViews

/** Neutral launcher affordance. Neither the shortcut nor widget reads any book or exposes its
 * title, cover, position, or contents to the launcher. No notification or background refresh.
 * On tap the normal reader entrypoint resumes the local place, never starts a new AI/audio request. */
internal object ContinueReadingPortal {
    const val ID="quiet-continue-reading"
    const val ACTION="com.quietpixel.readiumlab.CONTINUE_READING"
    enum class Request { ASKED_LAUNCHER, UNSUPPORTED, NOT_ACCEPTED }
    fun intent(context:Context)=Intent(context,MainActivity::class.java)
        .setAction(ACTION).setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
    fun shortcut(context:Context):ShortcutInfo=ShortcutInfo.Builder(context,ID)
        .setShortLabel(context.getString(R.string.continue_reading_label))
        .setLongLabel(context.getString(R.string.continue_reading_label))
        .setIcon(Icon.createWithResource(context,R.mipmap.ic_quiet_read))
        .setIntent(intent(context)).build()
    fun shortcutSupported(context:Context)=runCatching{
        context.getSystemService(ShortcutManager::class.java)?.isRequestPinShortcutSupported==true
    }.getOrDefault(false)
    fun widgetSupported(context:Context)=runCatching{
        AppWidgetManager.getInstance(context).isRequestPinAppWidgetSupported
    }.getOrDefault(false)
    /** Only called after a user chooses the specific request within the foreground reader UI. */
    fun requestShortcut(context:Context):Request {
        if(!shortcutSupported(context))return Request.UNSUPPORTED
        return runCatching{
            if(context.getSystemService(ShortcutManager::class.java).requestPinShortcut(shortcut(context),null))
                Request.ASKED_LAUNCHER else Request.NOT_ACCEPTED
        }.getOrDefault(Request.NOT_ACCEPTED)
    }
    fun requestWidget(context:Context):Request{
        if(!widgetSupported(context))return Request.UNSUPPORTED
        return runCatching{
            if(AppWidgetManager.getInstance(context).requestPinAppWidget(ComponentName(context,ContinueReadingWidget::class.java),null,null))
                Request.ASKED_LAUNCHER else Request.NOT_ACCEPTED
        }.getOrDefault(Request.NOT_ACCEPTED)
    }
    fun widgetTap(context:Context):PendingIntent=PendingIntent.getActivity(context,0,intent(context),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    fun views(context:Context)=RemoteViews(context.packageName,R.layout.quiet_continue_widget).apply{
        setOnClickPendingIntent(R.id.continue_root,widgetTap(context))
    }
}
/** Static home-screen button: no book indexing, I/O, analytics, inference or periodic work. */
class ContinueReadingWidget:AppWidgetProvider(){
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){
        if(ids.isNotEmpty())manager.updateAppWidget(ids,ContinueReadingPortal.views(context))
    }
}
