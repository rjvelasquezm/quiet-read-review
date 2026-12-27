package com.quietpixel.readiumlab

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/** A caller-owned resource acquired across a dispatcher boundary.
 * withContext's prompt cancellation can discard an already-acquired result
 * while dispatching it back. Keep ownership in this scope until the caller
 * actually resumes. The successful caller is still solely responsible for close.
 *
 * acquire must own/clean any partial acquisition that throws before returning.
 * release is synchronous; preserve the original acquisition/cancellation failure.
 */
internal object ResourceHandoff {
    suspend fun <T:Any> acquire(
        dispatcher:CoroutineDispatcher=Dispatchers.IO,
        release:(T)->Unit,
        open:suspend ()->T
    ):T {
        val pending=AtomicReference<T?>(null)
        try {
            val result=withContext(dispatcher){open().also{pending.set(it)}}
            currentCoroutineContext().ensureActive()
            // No suspension between relinquishing ownership and handing it back.
            pending.set(null)
            return result
        }catch(cause:Throwable){
            pending.getAndSet(null)?.let{resource->
                try{release(resource)}catch(cleanup:Throwable){
                    if(cleanup!==cause)cause.addSuppressed(cleanup)
                }
            }
            throw cause
        }
    }
}
