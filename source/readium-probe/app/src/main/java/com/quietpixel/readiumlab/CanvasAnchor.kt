package com.quietpixel.readiumlab

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

/** Changing native chrome must remain responsive even if a WebView has not
 * answered its asynchronous semantic-locator request. Never swallow cancellation. */
internal object CanvasAnchor {
    suspend fun <T> capture(fallback:T?,probe:suspend ()->T?):T? =
        try{withTimeoutOrNull(300L){probe()}?:fallback}
        catch(e:CancellationException){throw e}
        catch(e:Exception){fallback}

    suspend fun restore(move:suspend ()->Boolean):Boolean =
        try{withTimeoutOrNull(1500L){move()}?:false}
        catch(e:CancellationException){throw e}
        catch(e:Exception){false}
}
