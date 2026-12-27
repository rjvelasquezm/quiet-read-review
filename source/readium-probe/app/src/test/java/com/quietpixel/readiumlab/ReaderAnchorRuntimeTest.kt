package com.quietpixel.readiumlab

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ReaderAnchorRuntimeTest{
    @Test fun absentOrUnresponsiveWebViewAnchorDoesNotBlockActionsOrInventAnAnchor()=runBlocking{
        assertEquals("exact",ReaderAnchor.probe{"exact"})
        assertNull(ReaderAnchor.probe<String>{null})
        assertNull(ReaderAnchor.probe<String>{throw IllegalStateException("WebView unavailable")})
        assertNull(ReaderAnchor.probe{delay(2500);"late result"})
        assertTrue(runCatching{ReaderAnchor.probe<String>{throw CancellationException("book switched")}}.exceptionOrNull() is CancellationException)
    }
    @Test fun staleNavigationCannotCommitAfterBookMoveSearchShelfOrBackgroundChanges(){
        val visual=Any()
        val request=ReaderAnchor.Ticket("edition-a",10,11,12,visual)
        fun check(book:String?="edition-a",edition:Long=10,move:Long=11,search:Long=12,
                  view:Any?=visual,foreground:Boolean=true,shelf:Boolean=false)=
            ReaderAnchor.current(request,book,edition,move,search,view,foreground,shelf)
        assertTrue(check())
        assertFalse(check(book="edition-b"));assertFalse(check(edition=13))
        assertFalse(check(move=14));assertFalse(check(search=15))
        assertFalse(check(view=Any()));assertFalse(check(view=null))
        assertFalse(check(foreground=false));assertFalse(check(shelf=true))
        assertTrue(check())
    }
}
