package com.quietpixel.readiumlab

/** Single-request, main-owner-only queue. One current playback and a bounded
 * number of future ready or reserved synthesis results. Merely delivering a clip cannot advance the
 * audible cursor or complete the request. A future error waits for its turn. */
internal class SegmentLookahead<T>(private val count:Int,private val ahead:Int=1){
    init{require(count>0&&ahead in 1..2)}
    sealed interface Outcome<out T>{
        data class Ready<T>(val clip:T):Outcome<T>
        data class Failed(val reason:String):Outcome<Nothing>
    }
    data class Delivery<T>(val index:Int,val outcome:Outcome<T>)
    var completed:Int=0
        private set
    private var playing:Int?=null
    private var reserved:Int?=null
    private val ready=java.util.ArrayDeque<Delivery<T>>()
    private var retired=false
    val complete:Boolean get()=!retired&&completed==count
    val allRemainingReady:Boolean get()=!retired&&playing!=null&&reserved==null&&
        ready.none{it.outcome is Outcome.Failed}&&completed+1+ready.size==count
    fun isPlaying(index:Int)=!retired&&playing==index

    /** A serial worker can run one job at a time and retain at most [ahead]
     * ready/reserved future segments. Do not pass a known future failure. */
    fun reserve():Int?{
        if(retired||reserved!=null||completed==count||ready.any{it.outcome is Outcome.Failed})return null
        if(playing==null&&ready.isNotEmpty()||playing!=null&&ready.size>=ahead)return null
        val wanted=if(playing!=null)completed+1+ready.size else completed
        if(wanted>=count)return null
        reserved=wanted
        return wanted
    }
    /** Engine also checks its own request identity/generation before this call. */
    fun deliver(index:Int,outcome:Outcome<T>):Boolean{
        if(retired||reserved!=index||ready.size>=ahead)return false
        reserved=null
        ready.addLast(Delivery(index,outcome))
        return true
    }
    /** A ready following clip may be queued into the same physical stream before
     * the current boundary. It is still NOT logically playing/completed. */
    fun followingReady():Delivery<T>?{
        if(retired||playing==null)return null
        return ready.peekFirst()?.takeIf{it.index==completed+1&&it.outcome is Outcome.Ready}
    }
    /** Consume only the current index, never a future segment. */
    fun takeCurrent():Delivery<T>?{
        if(retired||playing!=null)return null
        val item=ready.peekFirst()?.takeIf{it.index==completed}?:return null
        ready.removeFirst()
        if(item.outcome is Outcome.Ready)playing=item.index
        else retired=true // terminal synthesis failure; no reservation after consumption.
        return item
    }
    /** Call only when every frame of this current track actually reached the head. */
    fun playbackCompleted(index:Int):Boolean{
        if(retired||playing!=index||index!=completed)return false
        playing=null
        completed++
        return true
    }
    fun cancel(){
        retired=true;playing=null;reserved=null;ready.clear()
    }
}
