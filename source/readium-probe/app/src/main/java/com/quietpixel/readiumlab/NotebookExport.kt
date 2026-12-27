package com.quietpixel.readiumlab

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.text.Normalizer
import java.util.Locale

/** Explicit multi-edition notebook export: no implicit hidden books, book contents,
 * progress history, network provider calls, or deletion. Only saved user marks/notes. */
internal object NotebookExport{
    const val MAX_BOOKS=64
    private const val MAX_MARKS=8192
    private const val MAX_BYTES=8*1024*1024
    data class Edition(val id:String,val title:String,val hidden:Boolean)
    data class Result(val bytes:ByteArray,val selectedBooks:Int,val booksWithMarks:Int,val marks:Int,val notes:Int)
    fun editions(context:Context):List<Edition>{
        val hidden=ShelfVisibility.hidden(context)
        return FixtureStore.shelf.value.map{Edition(it.id,it.title,it.id in hidden&&!it.sample)}
    }
    private val accents=Regex("\\p{M}+")
    private val spaces=Regex("\\s+")
    private fun normalize(value:String)=Normalizer.normalize(value,Normalizer.Form.NFD).replace(accents,"").lowercase(Locale.ROOT)
    class Selection(private val editions:List<Edition>){
        init{require(editions.map{it.id}.distinct().size==editions.size)}
        private val chosen=LinkedHashSet<String>()
        var includeHidden=false
            private set
        private val keyed=editions.associateBy{it.id}
        val hiddenAvailable=editions.any{it.hidden}
        val count get()=chosen.size
        fun selected(id:String)=id in chosen
        fun showHidden(value:Boolean){
            includeHidden=value
            if(!value)chosen.removeAll{keyed[it]?.hidden==true}
        }
        fun shown(query:String):List<Edition>{
            val terms=normalize(query.take(120)).trim().split(spaces).filter{it.isNotBlank()}
            return editions.filter{(includeHidden||!it.hidden)&&terms.all{term->term in normalize(it.title)}}
        }
        fun choose(id:String,value:Boolean):Boolean{
            val entry=keyed[id]?:return false
            if(value&&entry.hidden&&!includeHidden)return false
            if(!value){chosen.remove(id);return true}
            if(id in chosen)return true
            if(chosen.size>=MAX_BOOKS)return false
            chosen.add(id);return true
        }
        /** Bulk action deliberately never selects hidden items, even when shown. */
        fun chooseShown(query:String):Boolean{
            val extras=shown(query).filterNot{it.hidden||it.id in chosen}
            if(extras.size+chosen.size>MAX_BOOKS)return false
            chosen.addAll(extras.map{it.id});return true
        }
        fun clear(){chosen.clear()}
        fun snapshot()=editions.filter{it.id in chosen}
    }
    suspend fun prepare(context:Context,selection:List<Edition>):Result=withContext(Dispatchers.IO){
        require(selection.size in 1..MAX_BOOKS&&selection.map{it.id}.distinct().size==selection.size)
        val live=editions(context).associateBy{it.id}
        require(selection.all{live[it.id]==it}){"Library selection changed. Review it again."}
        val out=ByteArrayOutputStream()
        fun append(bytes:ByteArray){require(out.size().toLong()+bytes.size<=MAX_BYTES){"Notebook is too large. Select fewer books."};out.write(bytes)}
        fun appendText(text:String)=append(text.toByteArray(Charsets.UTF_8))
        appendText("Quiet Read — selected notebooks\nSaved highlights and notes only.\n")
        var bookCount=0;var marks=0;var notes=0
        for(entry in selection){
            val saved=Annotations.list(context,entry.id)
            require(saved.all{it.span.bookId==entry.id})
            if(saved.isEmpty())continue
            require(marks+saved.size<=MAX_MARKS){"Too many entries. Select fewer books."}
            marks+=saved.size;notes+=saved.count{it.note.isNotBlank()};bookCount++
            val label=entry.title.replace(Regex("[\\p{Cntrl}]")," ").trim().take(240).ifBlank{"Untitled book"}
            appendText("\n========================================\n")
            append(Annotations.export("$label · edition "+entry.id.take(12),saved))
        }
        // Do not create an empty file or silently skip unreadable annotations.
        require(bookCount>0){"No highlights or notes in the selected books."}
        val current=editions(context).associateBy{it.id}
        require(selection.all{current[it.id]==it}){"Library selection changed. Review it again."}
        Result(out.toByteArray(),selection.size,bookCount,marks,notes)
    }
    /** Save only to an explicit system-created content URI. Some providers cannot be read
     * back; a successful output write then reports unverified instead of claiming more. */
    suspend fun write(context:Context,uri:Uri,result:Result):Boolean=withContext(Dispatchers.IO){
        require(uri.scheme=="content"&&result.bytes.size in 1..MAX_BYTES)
        val resolver=context.contentResolver
        resolver.openOutputStream(uri,"wt")?.use{it.write(result.bytes)}?:error("Document output unavailable")
        try{resolver.openInputStream(uri)?.use{it.readNBytes(MAX_BYTES+1).contentEquals(result.bytes)}?:false}
        catch(e:CancellationException){throw e}catch(e:Exception){false}
    }
}
