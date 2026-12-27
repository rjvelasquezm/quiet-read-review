package com.quietpixel.readiumlab

import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Service-owned, warm native voice resource. Every JNI operation, including
 * initialization and release, occurs on one dedicated worker. Individual
 * Readium navigators can be recreated for exact page seeks without reloading
 * model weights. No text, PCM or publication data is retained in this class.
 *
 * The requesting engine waits on its own background worker, never UI.
 * A canceled navigator's queued request is discarded before native entry.
 */
internal class SerializedNarrationResource<T:AutoCloseable>(
    private val create:()->T,
    private val worker:ExecutorService=Executors.newSingleThreadExecutor()
):AutoCloseable {
    private val closed=AtomicBoolean(false)
    private var resource:T?=null // exclusively on the dedicated worker

    fun <R> use(canceled:AtomicBoolean,operation:(T)->R?):R?{
        if(closed.get()||canceled.get())return null
        val future=try{
            worker.submit(Callable<R?>{
                if(closed.get()||canceled.get())return@Callable null
                val active=resource?:create().also{resource=it}
                if(closed.get()||canceled.get())return@Callable null
                try{operation(active)}
                catch(e:Exception){
                    // A failed runtime must not poison all later narration sessions.
                    resource=null;runCatching{active.close()};throw e
                }catch(e:LinkageError){
                    resource=null;runCatching{active.close()};throw e
                }
            })
        }catch(_:RejectedExecutionException){return null}
        return try{future.get()}
        catch(e:ExecutionException){
            throw(e.cause?:e)
        }catch(e:InterruptedException){
            canceled.set(true);Thread.currentThread().interrupt();null
        }
    }

    override fun close(){
        if(!closed.compareAndSet(false,true))return
        // Queued calls see closed/canceled and never enter native inference.
        // Release is serialized after any already-running native operation.
        worker.execute{
            val old=resource;resource=null;runCatching{old?.close()}
        }
        worker.shutdown()
    }
}
