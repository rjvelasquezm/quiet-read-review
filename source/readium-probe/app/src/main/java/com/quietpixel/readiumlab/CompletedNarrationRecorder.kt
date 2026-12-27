package com.quietpixel.readiumlab

import android.content.Context
import kotlinx.coroutines.*
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication

/** Bounded opt-in audio completion receipts; no background AI, logs, timestamps, or copied prose.
 * One separate read-only publication handle per live narration session, lazily opened only when
 * a verified playback completion is offered. Does not block/own or modify the narrator. */
internal class CompletedNarrationRecorder(
    private val context:Context,private val scope:CoroutineScope,private val bookId:String,
    private val isCurrent:()->Boolean
) {
    private data class Pending(val locator:Locator,val revision:Long)
    private val queue=Channel<Pending>(capacity=8,onBufferOverflow=BufferOverflow.DROP_OLDEST)
    private var worker:Job?=null
    private var closed=false
    fun offer(completed:String,currentUtterance:String,playing:Boolean,audible:Locator?){
        if(closed)return
        val state=RememberedSources.audioState(context)
        if(!PlaybackEvidenceGate.matches(completed,currentUtterance,state.enabled,isCurrent(),playing,audible!=null))return
        val anchor=audible?:return
        // The token location supplies the correct spine; do NOT use its adjacent text, which
        // describes the final phrase rather than the whole utterance. Duplicate full text fails closed.
        val locator=anchor.copy(text=Locator.Text(highlight=completed))
        if(worker?.isActive!=true)worker=scope.launch{
            var publication:Publication?=null
            try{
                for(pending in queue){
                    val next=RememberedSources.audioState(context)
                    if(!isCurrent()||closed||!next.enabled||next.revision!=pending.revision)continue
                    try{
                        val pub=publication?:FixtureStore.open(context,bookId).also{publication=it}
                        if(!isCurrent()||closed)continue
                        val span=SourceResolver.selected(bookId,pub,pending.locator)?:continue
                        if(!isCurrent()||closed)continue
                        RememberedSources.rememberPlayed(context,span,pending.revision)
                    }catch(e:CancellationException){throw e}catch(e:Exception){/* fail closed; never disrupt narration */}
                }
            }finally{runCatching{publication?.close()}}
        }
        queue.trySend(Pending(locator,state.revision))
    }
    fun close(){closed=true;queue.close();worker?.cancel();worker=null}
}
