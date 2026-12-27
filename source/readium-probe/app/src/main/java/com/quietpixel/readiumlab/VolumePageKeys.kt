package com.quietpixel.readiumlab

import android.content.Context
import android.view.KeyEvent

/** Local, explicit opt-in. Never included in portable appearance backups. */
internal object VolumePageKeys{
    private const val PREFS="quiet-reading-controls"
    private const val ENABLED="volume-page-keys"
    fun enabled(context:Context)=runCatching{context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).getBoolean(ENABLED,false)}.getOrDefault(false)
    fun save(context:Context,value:Boolean)=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE).edit().putBoolean(ENABLED,value).commit()
}

/** Commit exactly one page turn on release of a single short press, only if the same
 * eligible reader state is still active. Holds/repeat/volume chords never turn pages. */
internal class PageKeyGate{
    data class Scope(val edition:String,val ticket:Long,val move:Long)
    enum class Decision{PASS,CONSUME,FORWARD,BACKWARD}
    private val held=mutableSetOf<Int>()
    private var scope:Scope?=null
    private var candidate:Int?=null
    fun clear(){held.clear();scope=null;candidate=null}
    fun invalidate(){candidate=null}
    fun handle(event:KeyEvent,current:Scope?):Decision{
        val key=event.keyCode
        if(key!=KeyEvent.KEYCODE_VOLUME_UP&&key!=KeyEvent.KEYCODE_VOLUME_DOWN)return Decision.PASS
        if(event.action==KeyEvent.ACTION_DOWN){
            if(key in held){
                if(event.repeatCount>0||event.isLongPress)candidate=null
                return Decision.CONSUME
            }
            if(current==null&&held.isEmpty())return Decision.PASS
            if(event.repeatCount!=0||!event.hasNoModifiers()||event.isCanceled||(event.flags and KeyEvent.FLAG_FALLBACK)!=0)return Decision.PASS
            // Both volume keys pressed together are not a page action. Platform accessibility
            // shortcut interception occurs outside this reader; no global key hooks are used.
            if(held.isNotEmpty())candidate=null
            else{candidate=key;scope=current}
            held.add(key)
            return Decision.CONSUME
        }
        if(event.action!=KeyEvent.ACTION_UP||key !in held)return Decision.PASS
        held.remove(key)
        val turn=candidate==key&&held.isEmpty()&&current!=null&&current==scope&&!event.isCanceled&&!event.isLongPress&&event.eventTime-event.downTime in 0L..499L
        if(held.isEmpty()){scope=null;candidate=null}
        return if(!turn)Decision.CONSUME else if(key==KeyEvent.KEYCODE_VOLUME_DOWN)Decision.FORWARD else Decision.BACKWARD
    }
}
