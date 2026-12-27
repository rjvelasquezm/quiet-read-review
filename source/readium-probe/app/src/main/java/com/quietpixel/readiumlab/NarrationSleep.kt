package com.quietpixel.readiumlab

/** A timer belongs to one listening session and is never persisted. A stale scheduled callback
 * cannot stop an independently started book or a timer that the reader replaced. */
internal class NarrationSleep{
    data class Ticket(val bookId:String,val revision:Long,val deadline:Long)
    companion object{
        val minuteChoices=listOf(5,10,15,30,45,60,90)
        fun minutesLeft(deadline:Long,now:Long)=((deadline-now).coerceAtLeast(0)+59_999L)/60_000L
    }
    private var revision=0L
    private var active:Ticket?=null
    fun arm(bookId:String,minutes:Int,now:Long):Ticket{
        require(bookId.matches(Regex("[a-f0-9]{64}"))&&minutes in minuteChoices&&now>=0)
        return Ticket(bookId,++revision,Math.addExact(now,minutes*60_000L)).also{active=it}
    }
    fun cancel(){active=null;++revision}
    fun ticket(bookId:String?)=active?.takeIf{it.bookId==bookId}
    fun owns(ticket:Ticket,bookId:String?)=active==ticket&&ticket.bookId==bookId
    fun expired(ticket:Ticket,bookId:String?,now:Long)=owns(ticket,bookId)&&now>=ticket.deadline
}
