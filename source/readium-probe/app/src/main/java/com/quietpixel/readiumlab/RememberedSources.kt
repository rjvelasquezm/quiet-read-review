package com.quietpixel.readiumlab

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Publication
import java.io.File
import java.io.FileNotFoundException

/** Local remembered source coordinates. No text, reading timer, or timestamps written to the
 * ledger. Explicit marks plus optional completed-playback receipts; no page-view monitoring.
 * Files are private and backup is disabled. Invalid records fail closed, not silently overwritten. */
internal object RememberedSources {
    private val mutex=Mutex()
    private val audioGuard=Any()
    private const val LIMIT=16*1024
    data class AudioState(val enabled:Boolean,val revision:Long)
    private fun audioPrefs(context:Context)=context.getSharedPreferences("quiet-played-memory",Context.MODE_PRIVATE)
    fun audioState(context:Context):AudioState=synchronized(audioGuard){
        val snapshot=audioPrefs(context).all
        AudioState(snapshot["enabled"] as? Boolean?:false,snapshot["revision"] as? Long?:0L)
    }
    fun setAudioEnabled(context:Context,enabled:Boolean)=synchronized(audioGuard){
        val p=audioPrefs(context);val old=audioState(context)
        p.edit().putBoolean("enabled",enabled).putLong("revision",old.revision+1L).apply()
    }
    private fun invalidateAudio(context:Context)=synchronized(audioGuard){
        val old=audioState(context)
        audioPrefs(context).edit().putLong("revision",old.revision+1L).apply()
    }
    data class Connection(val title:String,val source:EvidenceLedger.Evidence,val overlap:List<String>)
    private fun root(context:Context)=File(context.noBackupFilesDir,"remembered-sources")
    private fun file(context:Context,id:String):AtomicFile{
        require(id.matches(Regex("[a-f0-9]{64}")))
        val dir=root(context)
        if(!dir.exists()&&!dir.mkdirs())error("Could not create source ledger")
        return AtomicFile(File(dir,"$id.qre"))
    }
    private fun read(context:Context,id:String):EvidenceLedger{
        val record=file(context,id)
        val bytes=try{record.openRead().use{it.readNBytes(LIMIT+1)}}
        catch(e:FileNotFoundException){
            val base=record.baseFile
            if(!base.exists()&&!File(base.path+".bak").exists()&&!File(base.path+".new").exists())return EvidenceLedger.empty(id)
            throw e
        }
        require(bytes.size<=LIMIT)
        return EvidenceLedger.decode(id,bytes)
    }
    suspend fun remember(context:Context,span:SourceResolver.Span):Boolean=withContext(Dispatchers.IO){
        mutex.withLock {
            require(span.endParagraph==span.paragraph){"AI evidence supports one paragraph only."}
            val book=span.bookId
            val receipt=EvidenceLedger.receipt(book,
                EvidenceLedger.Position(span.spine,span.paragraph,span.start),
                EvidenceLedger.Position(span.spine,span.paragraph,span.end),
                span.exactText,EvidenceLedger.Proof.USER_MARKED)
            val previous=read(context,book)
            val next=previous.remember(receipt)
            write(context,book,next);true
        }
    }
    /** Recheck the opt-in revision inside the same mutex used to clear played records. */
    suspend fun rememberPlayed(context:Context,span:SourceResolver.Span,revision:Long):Boolean=withContext(Dispatchers.IO){
        mutex.withLock{
            if(span.endParagraph!=span.paragraph)return@withLock false
            val state=audioState(context)
            if(!state.enabled||state.revision!=revision)return@withLock false
            val receipt=EvidenceLedger.receipt(span.bookId,
                EvidenceLedger.Position(span.spine,span.paragraph,span.start),
                EvidenceLedger.Position(span.spine,span.paragraph,span.end),
                span.exactText,EvidenceLedger.Proof.AUDIO_COMPLETED)
            val old=read(context,span.bookId);val next=old.remember(receipt)
            if(next===old)return@withLock false
            write(context,span.bookId,next);true
        }
    }
    suspend fun clearPlayed(context:Context,id:String)=withContext(Dispatchers.IO){
        mutex.withLock{
            // Invalidate queued receipts so deleted history cannot be restored by older playback.
            invalidateAudio(context)
            val old=read(context,id)
            write(context,id,EvidenceLedger(id,old.records().filter{it.proof()!=EvidenceLedger.Proof.AUDIO_COMPLETED}))
        }
    }
    suspend fun earlier(context:Context,id:String,cursor:SourceResolver.Span):List<EvidenceLedger.Receipt> =withContext(Dispatchers.IO){
        if(id!=cursor.bookId)return@withContext emptyList()
        mutex.withLock{read(context,id).before(EvidenceLedger.Position(cursor.spine,cursor.paragraph,cursor.start),3)}
    }
    private fun write(context:Context,id:String,next:EvidenceLedger){
        val record=file(context,id);val stream=record.startWrite()
        try{stream.write(next.encode());record.finishWrite(stream)}
        catch(e:Exception){record.failWrite(stream);throw e}
    }
    suspend fun forget(context:Context,receipt:EvidenceLedger.Receipt)=withContext(Dispatchers.IO){
        mutex.withLock{val id=receipt.book();write(context,id,read(context,id).forget(receipt))}
    }
    suspend fun current(context:Context,id:String):List<EvidenceLedger.Receipt> =withContext(Dispatchers.IO){
        mutex.withLock{read(context,id).records()}
    }
    suspend fun clearCurrent(context:Context,id:String)=withContext(Dispatchers.IO){
        mutex.withLock{
            invalidateAudio(context)
            file(context,id).delete()
        }
    }
    /** Search only explicitly marked passages from other immutable book editions, on demand.
     * Scan at most the eight most recently written marked books and eight marks each; no full library scan.
     * Reads are snapshotted under lock, verified against the immutable EPUB by opening locally.
     * No upload, automatic trigger or generated claims of contradiction. */
    suspend fun related(context:Context,current:String,selected:String):List<Connection>{
        val shelf=FixtureStore.shelf.value.associateBy{it.id}
        val candidates=withContext(Dispatchers.IO){
            mutex.withLock {
                root(context).listFiles().orEmpty().filter{
                    it.isFile&&it.name.matches(Regex("[a-f0-9]{64}\\.qre"))&&it.nameWithoutExtension!=current&&it.nameWithoutExtension in shelf
                }.sortedByDescending{it.lastModified()}.take(8).mapNotNull{f->
                    val id=f.nameWithoutExtension
                    try{id to read(context,id).records().filter{it.proof()==EvidenceLedger.Proof.USER_MARKED}.takeLast(8)}
                    catch(e:Exception){null}
                }
            }
        }
        val verified=mutableListOf<EvidenceLedger.Evidence>()
        for((id,receipts) in candidates){
            if(receipts.isEmpty())continue
            val pub:Publication=try{FixtureStore.open(context,id)}
                catch(e:CancellationException){throw e}catch(e:Exception){continue}
            try{
                val sources=try{SourceResolver.reconstructMany(id,pub,receipts)}
                    catch(e:CancellationException){throw e}catch(e:Exception){emptyList()}
                verified.addAll(sources)
            }finally{pub.close()}
        }
        return withContext(Dispatchers.Default){
            MarkedConnections.find(current,selected,verified,3).mapNotNull{match->
                val title=shelf[match.evidence().receipt().book()]?.title?:return@mapNotNull null
                Connection(title,match.evidence(),match.overlap())
            }
        }
    }
}
