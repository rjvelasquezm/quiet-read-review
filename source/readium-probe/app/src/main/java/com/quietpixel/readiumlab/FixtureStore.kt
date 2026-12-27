package com.quietpixel.readiumlab

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.isProtected
import org.readium.r2.shared.publication.services.isRestricted
import org.readium.r2.shared.util.asset.AssetRetriever
import org.readium.r2.shared.util.http.DefaultHttpClient
import org.readium.r2.shared.util.getOrElse
import org.readium.r2.shared.util.toUrl
import org.readium.r2.streamer.PublicationOpener
import org.readium.r2.streamer.parser.epub.EpubParser
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

/** One process-wide library, one writer. Book IDs are SHA-256 of the unchanged EPUB.
 * Every cursor and mark is addressed explicitly to an immutable edition, never "currently selected"
 * by implication. Separate visual/audio publication handles can refer to the same edition.
 */
object FixtureStore {
    data class Book(val id:String,val title:String,val file:File,val journalDir:File,val sample:Boolean=false,val importedAt:Long=if(sample)0L else file.lastModified().coerceAtLeast(0))
    data class State(val bookId:String?=null,val locator:Locator?=null,val marks:List<FixtureJournal.Mark> = emptyList(),
                     val ready:Boolean=false,val writable:Boolean=false,val error:String?=null)
    private class Record(val journal:FixtureJournal,var state:State,val allowWrite:AtomicBoolean){
        var transferring=false
        var deferredPosition:Locator?=null
        val queued=LatestJournalWrite<State>()
    }
    data class TransferResult(val state:State,val cursorSuperseded:Boolean)
    data class Imported(val book:Book,val duplicate:Boolean)
    private val initializing=Mutex()
    private val importing=Mutex()
    private val recordMutex=Mutex()
    private val writer=Executors.newSingleThreadExecutor()
    private val writerDispatcher=writer.asCoroutineDispatcher()
    private val main=Handler(Looper.getMainLooper())
    private val mutable=MutableStateFlow(State())
    val state:StateFlow<State> = mutable
    private val shelfMutable=MutableStateFlow<List<Book>>(emptyList())
    val shelf:StateFlow<List<Book>> = shelfMutable
    private val records=mutableMapOf<String,Record>()
    private val cursorAuthority=CursorAuthority()
    private lateinit var libraryDir:File
    private var sampleId:String?=null
    private var initialized=false

    suspend fun ensure(context:Context) = initializing.withLock {
        if(initialized)return@withLock
        val result=withContext(Dispatchers.IO){
            val target=File(context.filesDir,"fidelity.epub")
            if(!target.exists()){
                val temp=File(context.filesDir,"fidelity.epub.tmp")
                context.assets.open("fidelity.epub").use{input->temp.outputStream().use{output->input.copyTo(output);output.fd.sync()}}
                java.nio.file.Files.move(temp.toPath(),target.toPath(),java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            }
            val sample=Book(EpubArchive.hash(target.toPath()),"A Laboratory of Small Decisions",target,File(context.filesDir,"position"),true)
            val root=File(context.filesDir,"books")
            root.mkdirs()
            val books=EpubArchive.list(root.toPath()).filter{it.id()!=sample.id}.map{fromEdition(it)}
            Triple(sample,root,listOf(sample)+books)
        }
        sampleId=result.first.id
        libraryDir=result.second
        shelfMutable.value=result.third
        val saved=context.getSharedPreferences("quiet-library",Context.MODE_PRIVATE).getString("active-edition",null)
        val selected=result.third.find{it.id==saved}?:result.first
        val record=try{loadRecord(selected)}catch(e:CancellationException){throw e}catch(e:Exception){
            val safe=loadRecord(result.first)
            safe.state=safe.state.copy(error="Previously selected edition could not open. Its records were not changed.")
            safe
        }
        mutable.value=record.state
        initialized=true
    }
    private fun fromEdition(e:EpubArchive.Edition)=Book(e.id(),e.title(),e.file().toFile(),File(e.file().parent.toFile(),"position"))
    private suspend fun loadRecord(book:Book):Record = recordMutex.withLock {
        records[book.id]?.let{return@withLock it}
        val pair=withContext(Dispatchers.IO){
            check(EpubArchive.hash(book.file.toPath())==book.id){"Stored EPUB has changed; original record preserved."}
            val journal=FixtureJournal(book.file,book.journalDir)
            journal to runCatching{journal.load()}
        }
        val old=pair.second.getOrNull()
        val ok=pair.second.isSuccess&&old?.recovered!=true
        Record(pair.first,State(book.id,old?.locator,old?.bookmarks.orEmpty(),true,ok,
            if(ok)null else "Position records need recovery; saved records preserved."),AtomicBoolean(ok)).also{records[book.id]=it}
    }
    private fun book(id:String):Book = shelfMutable.value.find{it.id==id}?:error("Unknown book edition.")
    private suspend fun openFile(context:Context,file:File):Publication {
        val http=DefaultHttpClient()
        val retriever=AssetRetriever(context.contentResolver,http)
        val asset=retriever.retrieve(file.toUrl(isDirectory=false)).getOrElse{error(it.toString())}
        val opened=PublicationOpener(EpubParser(http),emptyList()).open(asset,allowUserInteraction=false).getOrElse{error(it.toString())}
        if(opened.isProtected||opened.isRestricted){
            opened.close()
            throw EpubArchive.ImportError("Protected EPUB cannot open. Choose an unprotected EPUB; no DRM is removed.")
        }
        if(opened.readingOrder.isEmpty()){opened.close();throw EpubArchive.ImportError("EPUB has no readable sections. Choose a complete EPUB copy.")}
        return opened
    }
    suspend fun open(context:Context,bookId:String):Publication{
        ensure(context.applicationContext)
        val b=book(bookId)
        loadRecord(b)
        return ResourceHandoff.acquire(release={pub:Publication->pub.close()}){
            EpubArchive.verifyAdmission(b.file.toPath(),bookId)
            openFile(context,b.file)
        }
    }
    private fun commitSelection(context:Context,bookId:String,r:Record):State{
        context.getSharedPreferences("quiet-library",Context.MODE_PRIVATE).edit().putString("active-edition",bookId)
            .putLong("last-read-"+bookId,System.currentTimeMillis()).apply()
        mutable.value=r.state
        return r.state
    }
    /** Explicit selection after an already successful open (used by non-view callers/tests). */
    suspend fun select(context:Context,bookId:String):State{
        ensure(context.applicationContext)
        return commitSelection(context,bookId,loadRecord(book(bookId)))
    }
    internal data class Adoption<T:Any>(val state:State,val native:T)
    /** Main-thread, non-suspending native adoption transaction. open() has already
     * verified the exact source and loaded its record. Reading the prepared cursor
     * does not change recency or the active edition. Only a successful and current
     * native installation may publish selection, with no suspension in between.
     * The caller retains ownership of unadopted publication/native resources. */
    internal fun <T:Any> adoptOpened(context:Context,bookId:String,current:()->Boolean,install:(State)->T):Adoption<T>?{
        check(Looper.myLooper()==Looper.getMainLooper())
        if(!current())return null
        val record=requireNotNull(records[bookId]){"Edition not prepared."}
        val native=install(record.state)
        if(!current())return null
        return Adoption(commitSelection(context,bookId,record),native)
    }
    fun snapshot(bookId:String):State?=records[bookId]?.state
    internal suspend fun backupSnapshot(context:Context,id:String):State{
        ensure(context.applicationContext)
        val record=loadRecord(book(id))
        check(record.state.ready&&record.state.writable&&record.allowWrite.get()&&!record.transferring){"A reading journal needs recovery before backup."}
        return record.state
    }
    internal suspend fun inspectBackupBook(context:Context,file:File,id:String):Publication=ResourceHandoff.acquire(release={pub:Publication->pub.close()}){
        EpubArchive.verifyAdmission(file.toPath(),id)
        openFile(context,file)
    }
    /** Metadata/thumbnail reads do not select a book or change reading history. */
    internal suspend fun shelfDetails(context:Context,bookId:String):ShelfMetadata.Detail{
        ensure(context.applicationContext)
        val entry=book(bookId)
        // Preserve existing journal/progress loading on a warm shelf cache hit.
        loadRecord(entry)
        val stamp=withContext(Dispatchers.IO){ShelfMetadataCache.stamp(entry)}
        if(stamp!=null){
            val cached=withContext(Dispatchers.IO){ShelfMetadataCache.read(context,entry,stamp)}
            if(cached!=null)return cached
        }
        // Fresh metadata still requires ordinary verified immutable EPUB admission and parsing.
        // Own the publication inside one IO scope. A cancellation on the dispatcher
        // handoff must not discard an open publication before its caller can close it.
        return withContext(Dispatchers.IO){
            EpubArchive.verifyAdmission(entry.file.toPath(),bookId)
            val pub=openFile(context,entry.file)
            try{
                val detail=ShelfMetadata.read(pub)
                if(stamp!=null)ShelfMetadataCache.write(context,entry,stamp,detail)
                detail
            }finally{pub.close()}
        }
    }
    /** Explicit local edition inspection does not select the book or change reading history. */
    internal suspend fun editionDetails(context:Context,bookId:String):EditionDetails.Info{
        ensure(context.applicationContext)
        val entry=book(bookId)
        val pub=open(context,bookId)
        try{return withContext(Dispatchers.IO){EditionDetails.read(entry,pub)}}finally{pub.close()}
    }
    suspend fun refresh(context:Context){
        ensure(context.applicationContext)
        val recovered=withContext(Dispatchers.IO){EpubArchive.list(libraryDir.toPath()).filter{it.id()!=sampleId}.map{fromEdition(it)}}
        val known=shelfMutable.value
        shelfMutable.value=(known+recovered).distinctBy{it.id}.sortedWith(compareBy<Book>{!it.sample}.thenBy{it.title.lowercase()}.thenBy{it.id})
    }
    /** Selected URI only; no persistent grant or broad filesystem permission needed. */
    suspend fun import(context:Context,uri:Uri):Imported = importing.withLock {
        ensure(context.applicationContext)
        refresh(context)
        require(uri.scheme=="content"||uri.scheme=="file"){"Only a locally selected EPUB can be imported."}
        val oldShelf=shelfMutable.value
        val result=withContext(Dispatchers.IO){
            val input=context.contentResolver.openInputStream(uri)?:error("Could not read selected EPUB.")
            val stage=input.use{EpubArchive.stage(it,libraryDir.toPath())}
            stage.use{
                val same=oldShelf.find{it.id==stage.id()}
                if(same!=null){
                    check(EpubArchive.hash(same.file.toPath())==same.id){"Existing edition is damaged; left untouched."}
                    Imported(same,true)
                }else{
                    // Actual Readium parsing of the staged file before publishing. Never flatten or reconstruct.
                    val publication=openFile(context,stage.file().toFile())
                    val title=try{publication.metadata.title?:"Untitled EPUB"}finally{publication.close()}
                    val committed=stage.commit(title)
                    Imported(fromEdition(committed),false)
                }
            }
        }
        if(shelfMutable.value.none{it.id==result.book.id})
            shelfMutable.value=(shelfMutable.value+result.book).sortedWith(compareBy<Book>{!it.sample}.thenBy{it.title.lowercase()}.thenBy{it.id})
        result
    }
    internal fun claimNarrationCursor(bookId:String):CursorAuthority.Ticket{
        check(Looper.myLooper()==Looper.getMainLooper())
        return cursorAuthority.begin(bookId)
    }
    internal fun releaseNarrationCursor(ticket:CursorAuthority.Ticket?){
        check(Looper.myLooper()==Looper.getMainLooper())
        cursorAuthority.release(ticket)
    }
    internal fun positionFromNarration(ticket:CursorAuthority.Ticket,anchor:Locator){
        check(Looper.myLooper()==Looper.getMainLooper())
        if(cursorAuthority.owns(ticket))writePosition(ticket.bookId,anchor)
    }
    fun position(bookId:String,anchor:Locator){
        check(Looper.myLooper()==Looper.getMainLooper())
        if(cursorAuthority.allowsVisual(bookId))writePosition(bookId,anchor)
    }
    private fun writePosition(bookId:String,anchor:Locator){
        val r=records[bookId]?:return // Never route a late callback to another edition.
        val old=r.state
        if(r.transferring){
            // A later real navigation wins over the restore cursor rather than being lost.
            if(anchor!=old.locator||r.deferredPosition!=null)r.deferredPosition=anchor
            return
        }
        if(!old.ready||old.locator==anchor)return
        val next=old.copy(locator=anchor);r.state=next
        if(mutable.value.bookId==bookId)mutable.value=next
        persist(r,next)
    }
    fun bookmark(bookId:String,anchor:Locator):Boolean{
        check(Looper.myLooper()==Looper.getMainLooper())
        val r=records[bookId]?:return false
        val old=r.state
        if(!old.writable||r.transferring)return false
        val label=anchor.text.highlight?.take(80)?.takeIf{it.isNotBlank()}?:"Bookmark "+(old.marks.size+1)
        val next=old.copy(locator=old.locator?:anchor,marks=old.marks+FixtureJournal.Mark(UUID.randomUUID().toString(),anchor,label))
        r.state=next
        if(mutable.value.bookId==bookId)mutable.value=next
        persist(r,next)
        return true
    }
    enum class BookmarkChange{ADDED,REMOVED}
    /** Bookmark mutations are durable before reporting success. Never remove by href or percent.
     * A cursor movement during a queued mark write is deferred and then preserved exactly. */
    internal suspend fun toggleBookmark(bookId:String,anchor:Locator):BookmarkChange{
        check(Looper.myLooper()==Looper.getMainLooper())
        val r=records[bookId]?:error("Book unavailable")
        val before=r.state
        check(before.ready&&before.writable&&r.allowWrite.get()&&!r.transferring&&mutable.value.bookId==bookId)
        val existing=BookmarkPlace.onPage(before.marks,anchor)
        val marks=if(existing!=null)before.marks.filterNot{it.id==existing.id} else {
            require(before.marks.size<2048){"Bookmark limit reached."}
            before.marks+FixtureJournal.Mark(UUID.randomUUID().toString(),anchor,BookmarkPlace.name(anchor,before.marks.size+1))
        }
        writeBookmarkChange(bookId,r,before,anchor,marks)
        return if(existing==null)BookmarkChange.ADDED else BookmarkChange.REMOVED
    }
    internal suspend fun removeBookmark(bookId:String,markId:String):Boolean{
        check(Looper.myLooper()==Looper.getMainLooper())
        val r=records[bookId]?:return false
        val before=r.state
        check(before.ready&&before.writable&&r.allowWrite.get()&&!r.transferring&&mutable.value.bookId==bookId)
        val mark=before.marks.firstOrNull{it.id==markId}?:return false
        writeBookmarkChange(bookId,r,before,mark.locator,before.marks.filterNot{it.id==markId})
        return true
    }
    private suspend fun writeBookmarkChange(bookId:String,r:Record,before:State,fallback:Locator,marks:List<FixtureJournal.Mark>){
        check(r.state==before&&!r.transferring&&r.allowWrite.get())
        r.transferring=true;r.deferredPosition=null
        withContext(NonCancellable){
            try{
                val desired=before.copy(locator=before.locator?:fallback,marks=marks.toList())
                withContext(writerDispatcher){
                    check(r.allowWrite.get()){"Bookmark storage needs recovery."}
                    r.journal.save(requireNotNull(desired.locator),desired.marks)
                }
                r.state=desired
                if(mutable.value.bookId==bookId)mutable.value=desired
                val later=r.deferredPosition;r.deferredPosition=null;r.transferring=false
                if(later!=null&&later!=desired.locator)position(bookId,later)
            }catch(e:Exception){
                r.transferring=false
                val later=r.deferredPosition;r.deferredPosition=null
                r.allowWrite.set(false)
                r.state=before.copy(writable=false,error="Bookmark save failed; original records preserved.")
                if(mutable.value.bookId==bookId)mutable.value=r.state
                if(later!=null)position(bookId,later)
                throw e
            }
        }
    }
    /**
     * Commits only the prevalidated preview against exactly the expected local snapshot.
     * The UI must confirm first; if another cursor arrives during this queued single-writer
     * operation, preserve that newer cursor after the successful commit. On failure leave
     * previously committed marks untouched and retain any recoverable journal bytes.
     */
    suspend fun applyProgress(bookId:String,expected:State,locator:Locator,marks:List<FixtureJournal.Mark>):TransferResult{
        return commitProgress(bookId,expected,locator,marks,true)
    }
    internal suspend fun applyBackupProgress(bookId:String,expected:State,locator:Locator,marks:List<FixtureJournal.Mark>):TransferResult =
        commitProgress(bookId,expected,locator,marks,false)
    private suspend fun commitProgress(bookId:String,expected:State,locator:Locator,marks:List<FixtureJournal.Mark>,selected:Boolean):TransferResult{
        check(Looper.myLooper()==Looper.getMainLooper())
        val r=records[bookId]?:error("Book unavailable")
        check(expected.bookId==bookId&&r.state==expected&&expected.ready&&expected.writable&&
            r.allowWrite.get()&&!r.transferring&&(!selected||mutable.value.bookId==bookId)){"Reading progress changed. Preview again."}
        val previous=expected.marks.associateBy{it.id}
        val next=marks.associateBy{it.id}
        require(marks.size<=2048&&next.size==marks.size&&previous.all{(id,mark)->next[id]==mark}){
            "Existing bookmarks cannot be overwritten."
        }
        r.transferring=true;r.deferredPosition=null
        // Cancellation after a durable write must not prevent the store from publishing its result.
        return withContext(NonCancellable){
            try{
                val desired=expected.copy(locator=locator,marks=marks.toList())
                withContext(writerDispatcher){
                    check(r.allowWrite.get()){ "Position journal needs recovery." }
                    r.journal.save(locator,desired.marks)
                }
                r.state=desired
                if(mutable.value.bookId==bookId)mutable.value=desired
                val later=r.deferredPosition
                r.deferredPosition=null;r.transferring=false
                if(later!=null&&later!=locator){
                    position(bookId,later)
                    TransferResult(r.state,true)
                }else TransferResult(desired,false)
            }catch(e:Exception){
                r.transferring=false
                val later=r.deferredPosition;r.deferredPosition=null
                r.allowWrite.set(false)
                r.state=r.state.copy(writable=false,error="Progress save failed; original records preserved. Reopen before retry.")
                if(mutable.value.bookId==bookId)mutable.value=r.state
                // Keep the newer position in memory; the journal is now read-only.
                if(later!=null)position(bookId,later)
                throw e
            }
        }
    }
    private fun persist(r:Record,snapshot:State){
        if(snapshot.locator==null||!r.allowWrite.get())return
        val ticket=r.queued.offer(snapshot)
        writer.execute{
            // Keep the original FIFO position of each submission. An older pending progress
            // snapshot may be skipped, never moved after an explicit durable mark/restore.
            val accepted=r.queued.claim(ticket)?:return@execute
            if(!r.allowWrite.get())return@execute
            val anchor=accepted.locator?:return@execute
            try{r.journal.save(anchor,accepted.marks)}catch(e:Exception){
                r.allowWrite.set(false)
                main.post{
                    r.state=r.state.copy(writable=false,error="Position save failed; existing records preserved.")
                    if(mutable.value.bookId==snapshot.bookId)mutable.value=r.state
                }
            }
        }
    }
}
