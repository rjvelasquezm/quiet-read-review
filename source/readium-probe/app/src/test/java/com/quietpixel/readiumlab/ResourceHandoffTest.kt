package com.quietpixel.readiumlab

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.util.ArrayDeque
import kotlin.coroutines.CoroutineContext

/** Exact two-dispatcher ordering. No sleeps, device or scheduler race assumptions. */
class ResourceHandoffTest{
    private class QueueDispatcher:CoroutineDispatcher(){
        private val queue=ArrayDeque<Runnable>()
        override fun dispatch(context:CoroutineContext,block:Runnable){queue.addLast(block)}
        val pending:Int get()=queue.size
        fun step(){queue.removeFirst().run()}
        fun drain(){var limit=100;while(queue.isNotEmpty()){check(limit-->0);step()}}
    }
    private class Resource{
        var closes=0
        fun close(){closes++}
    }
    @Test fun cancellationAfterIoAcquisitionBeforeCallerDispatchClosesExactlyOnce(){
        val caller=QueueDispatcher();val io=QueueDispatcher()
        val resource=Resource()
        var delivered:Resource?=null;var failure:Throwable?=null
        val job=CoroutineScope(SupervisorJob()+caller).launch {
            try{delivered=ResourceHandoff.acquire(io,Resource::close){resource}}
            catch(e:Throwable){failure=e;throw e}
        }
        caller.step();assertEquals(1,io.pending)
        io.step();assertEquals(1,caller.pending)
        assertEquals(0,resource.closes);assertNull(delivered)
        job.cancel(CancellationException("cancel during return dispatch"))
        caller.drain();io.drain()
        assertTrue(job.isCancelled);assertTrue(job.isCompleted)
        assertTrue(failure is CancellationException)
        assertNull(delivered);assertEquals(1,resource.closes)
    }
    @Test fun successfulHandoffDoesNotCloseOrChangeExactResource(){
        val caller=QueueDispatcher();val io=QueueDispatcher()
        val exact=Resource();var delivered:Resource?=null
        val job=CoroutineScope(SupervisorJob()+caller).launch{
            delivered=ResourceHandoff.acquire(io,Resource::close){exact}
        }
        caller.step();io.step();assertNull(delivered)
        caller.drain()
        assertTrue(job.isCompleted);assertFalse(job.isCancelled)
        assertSame(exact,delivered);assertEquals(0,exact.closes)
        delivered!!.close();assertEquals(1,exact.closes)
    }
    @Test fun cancellationBeforeAcquireDoesNotOpenOrClose(){
        val caller=QueueDispatcher();val io=QueueDispatcher()
        var opens=0;var closes=0;var delivered:Resource?=null
        val job=CoroutineScope(SupervisorJob()+caller).launch{
            delivered=ResourceHandoff.acquire(io,{_:Resource->closes++}){opens++;Resource()}
        }
        caller.step();job.cancel();io.drain();caller.drain()
        assertTrue(job.isCancelled);assertTrue(job.isCompleted)
        assertEquals(0,opens);assertEquals(0,closes);assertNull(delivered)
    }
    @Test fun failureBeforeResourceReturnedPreservesExactFailure(){
        val caller=QueueDispatcher();val io=QueueDispatcher()
        val cause=IllegalArgumentException("admission rejected")
        var captured:Throwable?=null;var closes=0
        val job=CoroutineScope(SupervisorJob()+caller).launch{
            try{ResourceHandoff.acquire(io,{_:Resource->closes++}){throw cause}}
            catch(e:Throwable){captured=e}
        }
        caller.step();io.step();caller.drain()
        assertTrue(job.isCompleted)
        // Coroutine stack-trace recovery may wrap the original exception with
        // an equal type/message and the original as its cause.
        assertEquals(cause.javaClass,captured?.javaClass);assertEquals(cause.message,captured?.message)
        assertTrue(generateSequence(captured){it.cause}.any{it===cause})
        assertEquals(0,closes)
    }
    @Test fun cleanupFailureDoesNotReplaceCancellation(){
        val caller=QueueDispatcher();val io=QueueDispatcher()
        val exact=Resource();val cleanup=IllegalStateException("close failed")
        var captured:Throwable?=null
        val job=CoroutineScope(SupervisorJob()+caller).launch{
            try{ResourceHandoff.acquire(io,{r:Resource->r.close();throw cleanup}){exact}}
            catch(e:Throwable){captured=e;throw e}
        }
        caller.step();io.step();job.cancel(CancellationException("retired"))
        caller.drain()
        assertTrue(captured is CancellationException)
        assertTrue(captured!!.suppressed.any{it===cleanup})
        assertEquals(1,exact.closes)
    }
    @Test fun sameDispatcherCancellationBeforeTransferClosesInsteadOfDelivering(){
        val caller=QueueDispatcher()
        val resource=Resource();var delivered:Resource?=null
        val job=CoroutineScope(SupervisorJob()+caller).launch{
            delivered=ResourceHandoff.acquire(caller,Resource::close){
                currentCoroutineContext()[Job]!!.cancel(CancellationException("already retired"))
                resource
            }
        }
        caller.drain()
        assertTrue(job.isCancelled);assertTrue(job.isCompleted)
        assertNull(delivered);assertEquals(1,resource.closes)
    }
    @Test fun realStagedPrivateDirectoryRemovedOnLostHandoff(){
        val caller=QueueDispatcher();val io=QueueDispatcher()
        var made:File?=null;var delivered:File?=null
        val job=CoroutineScope(SupervisorJob()+caller).launch{
            delivered=ResourceHandoff.acquire(io,{f:File->assertTrue(f.deleteRecursively())}){
                Files.createTempDirectory("quiet-cancel-stage-test").toFile().also{made=it}
            }
        }
        caller.step();io.step();assertTrue(made!!.isDirectory)
        job.cancel();caller.drain()
        assertNull(delivered);assertFalse(made!!.exists())
    }
}
