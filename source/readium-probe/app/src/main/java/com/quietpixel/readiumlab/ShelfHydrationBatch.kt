package com.quietpixel.readiumlab

import android.os.Handler
import android.os.Looper
import android.os.SystemClock

/** Main-owner-only bounded display coalescer. The first hydrated edition is
 * published immediately, rapid later results share a 100 ms window, and a
 * timer publishes even if the next local EPUB parse is slow. Final state is
 * published immediately; cancellation cannot render a retired shelf. */
internal class ShelfHydrationBatch(
    private val isCurrent:()->Boolean,
    private val publish:()->Unit,
    private val intervalMillis:Long=100L,
    private val handler:Handler=Handler(Looper.getMainLooper()),
    private val clock:()->Long={SystemClock.uptimeMillis()}
){
    init{require(intervalMillis>0)}
    private var closed=false
    private var pending=false
    private var scheduled=false
    private var lastPublish:Long?=null
    private val task=Runnable{scheduled=false;flush()}
    private fun live()=!closed&&isCurrent()
    private fun removeTimer(){
        if(scheduled)handler.removeCallbacks(task)
        scheduled=false
    }
    private fun flush(){
        removeTimer()
        if(!live()){pending=false;return}
        if(!pending)return
        pending=false
        lastPublish=clock()
        publish()
    }
    fun changed(){
        if(!live())return
        pending=true
        val last=lastPublish
        val elapsed=last?.let{(clock()-it).coerceAtLeast(0)}
        if(elapsed==null||elapsed>=intervalMillis){flush();return}
        if(!scheduled){
            scheduled=handler.postDelayed(task,(intervalMillis-elapsed).coerceAtLeast(1L))
            // A quitting owner looper cannot retain a dirty state indefinitely.
            if(!scheduled)flush()
        }
    }
    fun finish(){
        if(live())flush()
        cancel()
    }
    fun cancel(){
        closed=true;pending=false;removeTimer()
    }
}
