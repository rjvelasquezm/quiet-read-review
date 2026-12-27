package com.quietpixel.readiumlab

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Native Library, navigation, narration and bookmark actions cannot wait indefinitely
 * on a WebView callback. A missing semantic locator must not erase an existing journal. */
internal object ReaderAnchor {
    private const val LIMIT_MS=1200L
    suspend fun <T> probe(read:suspend ()->T?):T? =
        try{withTimeoutOrNull(LIMIT_MS){read()}}
        catch(e:CancellationException){throw e}
        catch(e:Exception){null}

    data class Ticket(val book:String,val editionEpoch:Long,val moveEpoch:Long,val searchEpoch:Long,val visual:Any)
    fun current(ticket:Ticket,book:String?,editionEpoch:Long,moveEpoch:Long,searchEpoch:Long,
                visual:Any?,foreground:Boolean,libraryOpen:Boolean):Boolean =
        foreground&&!libraryOpen&&ticket.book==book&&ticket.editionEpoch==editionEpoch&&
            ticket.moveEpoch==moveEpoch&&ticket.searchEpoch==searchEpoch&&ticket.visual===visual

}
