package com.quietpixel.readiumlab

/**
 * Exclusive right to update the canonical persisted location for a book.
 * Main-thread only. A user-selected silent locator may be committed only
 * while no narration route owns that edition. A route ticket cannot be
 * reused after pause/seek/teardown, including when the next route narrates
 * the exact same book. The visual navigator is an observation, never a
 * second persistence owner while speech is active.
 */
internal class CursorAuthority {
    class Ticket internal constructor(val bookId:String,private val epoch:Long)
    private var epoch=0L
    private var active:Ticket?=null
    fun begin(bookId:String):Ticket=Ticket(bookId,++epoch).also{active=it}
    fun owns(ticket:Ticket)=active==ticket
    fun allowsVisual(bookId:String)=active?.bookId!=bookId
    fun release(ticket:Ticket?){if(ticket!=null&&active==ticket){active=null;++epoch}}
}
