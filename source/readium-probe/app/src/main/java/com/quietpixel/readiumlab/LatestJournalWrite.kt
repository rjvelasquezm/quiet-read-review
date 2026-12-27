package com.quietpixel.readiumlab

import java.util.concurrent.atomic.AtomicReference

/** Coalesce superseded best-effort journal snapshots without reordering the single writer.
 * Each original queue entry still reaches the executor, but stale ones need no disk I/O.
 * Explicit bookmark/restore commits use their separate FIFO barriers, never this slot. */
internal class LatestJournalWrite<T:Any>{
    class Ticket<T:Any> internal constructor(val snapshot:T)
    private val pending=AtomicReference<Ticket<T>?>(null)
    fun offer(snapshot:T):Ticket<T> = Ticket(snapshot).also{pending.set(it)}
    fun claim(ticket:Ticket<T>):T?=if(pending.compareAndSet(ticket,null))ticket.snapshot else null
}
