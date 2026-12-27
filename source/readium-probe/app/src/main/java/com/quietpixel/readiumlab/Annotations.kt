package com.quietpixel.readiumlab

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import java.util.UUID

/** Ordinary local highlights and user notes, distinct from optional AI memory.
 * Source coordinates and locator belong to one immutable EPUB edition.
 * All writes are serialized, bounded, checksum-protected and atomic. */
internal object Annotations {
    private const val MAX_FILE=4*1024*1024
    private const val MAX_MARKS=512
    private const val MAX_NOTE=4000
    private val mutex=Mutex()
    data class Mark(val id:String,val locator:Locator,val span:SourceResolver.Span,val note:String)
    private fun file(context:Context,id:String):AtomicFile{
        require(id.matches(Regex("[a-f0-9]{64}")))
        val dir=File(context.noBackupFilesDir,"annotations")
        check(dir.isDirectory||dir.mkdirs())
        return AtomicFile(File(dir,"$id.json"))
    }
    private fun digest(value:String)=MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
        .joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun valid(bookId:String,mark:Mark){
        require(mark.id.matches(Regex("[a-f0-9-]{36}"))&&mark.span.bookId==bookId)
        val span=mark.span
        require(span.spine>=0&&span.paragraph>=0&&span.start>=0&&span.end>0&&span.endParagraph>=span.paragraph&&
            (span.endParagraph.toLong()-span.paragraph)<=63&&span.exactText.length in 1..5000)
        if(span.paragraph==span.endParagraph)require(span.end>span.start&&span.end-span.start==span.exactText.length)
        else require(span.exactText.count{it=='\n'}==span.endParagraph-span.paragraph)
        require(mark.note.length<=MAX_NOTE)
        val href=java.net.URI(mark.locator.href.toString())
        require(!href.isAbsolute&&href.rawAuthority==null&&!href.toString().startsWith("//"))
        require(!mark.locator.text.highlight.isNullOrBlank())
    }
    private fun encode(bookId:String,marks:List<Mark>):ByteArray{
        require(marks.size<=MAX_MARKS&&marks.map{it.id}.distinct().size==marks.size)
        val values=JSONArray()
        for(mark in marks){
            valid(bookId,mark)
            val span=mark.span
            values.put(JSONObject().put("id",mark.id).put("locator",mark.locator.toJSON())
                .put("spine",span.spine).put("paragraph",span.paragraph).put("start",span.start).put("end",span.end)
                .put("endParagraph",span.endParagraph).put("quote",span.exactText).put("note",mark.note))
        }
        val payload=JSONObject().put("version",2).put("edition",bookId).put("marks",values).toString()
        return JSONObject().put("payload",payload).put("sha256",digest(payload)).toString().toByteArray(Charsets.UTF_8)
            .also{require(it.size<=MAX_FILE){"Annotation storage limit reached."}}
    }
    private fun decode(bookId:String,bytes:ByteArray):List<Mark>{
        require(bytes.size<=MAX_FILE)
        val envelope=JSONObject(bytes.toString(Charsets.UTF_8))
        val payload=envelope.getString("payload")
        require(envelope.getString("sha256")==digest(payload)){"Annotation checksum mismatch."}
        val root=JSONObject(payload)
        val version=root.getInt("version");require(version in 1..2&&root.getString("edition")==bookId)
        val values=root.getJSONArray("marks")
        require(values.length()<=MAX_MARKS)
        val marks=(0 until values.length()).map{i->
            val item=values.getJSONObject(i)
            val mark=Mark(item.getString("id"),requireNotNull(Locator.fromJSON(item.getJSONObject("locator"))),
                SourceResolver.Span(bookId,item.getInt("spine"),item.getInt("paragraph"),item.getInt("start"),item.getInt("end"),item.getString("quote"),if(version==1)item.getInt("paragraph")else item.getInt("endParagraph")),item.getString("note"))
            valid(bookId,mark);mark
        }
        require(marks.map{it.id}.distinct().size==marks.size)
        return marks
    }
    private fun read(context:Context,bookId:String):List<Mark>{
        val record=file(context,bookId)
        val bytes=try{record.openRead().use{it.readNBytes(MAX_FILE+1)}}catch(e:FileNotFoundException){
            val base=record.baseFile
            if(!base.exists()&&!File(base.path+".bak").exists()&&!File(base.path+".new").exists())return emptyList()
            throw e
        }
        return decode(bookId,bytes)
    }
    private fun write(context:Context,bookId:String,marks:List<Mark>){
        val data=encode(bookId,marks)
        val record=file(context,bookId);val stream=record.startWrite()
        try{stream.write(data);record.finishWrite(stream)}catch(e:Exception){record.failWrite(stream);throw e}
    }
    suspend fun list(context:Context,bookId:String):List<Mark> = withContext(Dispatchers.IO){mutex.withLock{read(context,bookId)}}
    /** Only a selection validated against the actual immutable local publication can create a mark.
     * Saving the same exact span reuses the ID and preserves its note unless an edit is explicit. */
    suspend fun add(context:Context,bookId:String,pub:Publication,locator:Locator,note:String?=null):Mark{
        require(note==null||note.length<=MAX_NOTE)
        val span=requireNotNull(SourceResolver.selectedRange(bookId,pub,locator)){"Select an unambiguous passage within this section."}
        return withContext(Dispatchers.IO){mutex.withLock{
            val old=read(context,bookId)
            val existing=old.firstOrNull{it.span==span}
            if(existing!=null){
                if(note==null||note==existing.note)return@withLock existing
                val changed=existing.copy(note=note);write(context,bookId,old.map{if(it.id==existing.id)changed else it});return@withLock changed
            }
            check(old.size<MAX_MARKS){"Annotation limit reached."}
            val added=Mark(UUID.randomUUID().toString(),locator,span,note.orEmpty())
            write(context,bookId,old+added);added
        }}
    }
    suspend fun edit(context:Context,bookId:String,id:String,note:String):Mark=withContext(Dispatchers.IO){mutex.withLock{
        require(note.length<=MAX_NOTE)
        val old=read(context,bookId)
        val existing=old.firstOrNull{it.id==id}?:error("Note not found.")
        val changed=existing.copy(note=note)
        if(changed!=existing)write(context,bookId,old.map{if(it.id==id)changed else it})
        changed
    }}
    suspend fun remove(context:Context,bookId:String,id:String):Boolean=withContext(Dispatchers.IO){mutex.withLock{
        val old=read(context,bookId)
        if(old.none{it.id==id})return@withLock false
        write(context,bookId,old.filterNot{it.id==id});true
    }}
    suspend fun portable(context:Context,id:String):ByteArray=withContext(Dispatchers.IO){mutex.withLock{encode(id,read(context,id))}}
    suspend fun verifyPortable(id:String,pub:Publication,bytes:ByteArray):List<Mark>{
        val marks=decode(id,bytes)
        for(mark in marks){
            val range=SourceResolver.selectedRange(id,pub,mark.locator)
            // Legacy v1 marks were verified by the older single-paragraph matcher.
            require(range==mark.span||(mark.span.paragraph==mark.span.endParagraph&&
                SourceResolver.selected(id,pub,mark.locator)==mark.span)){"Annotation source cannot be verified."}
        }
        return marks
    }
    data class Merge(val added:Int,val kept:Int)
    suspend fun mergeVerified(context:Context,id:String,pub:Publication,bytes:ByteArray):Merge{
        val incoming=verifyPortable(id,pub,bytes)
        return withContext(Dispatchers.IO){mutex.withLock{
            val old=read(context,id)
            val result=old.toMutableList();var added=0
            for(mark in incoming){
                if(result.none{it.id==mark.id||it.span==mark.span}){result.add(mark);added++}
            }
            if(added>0)write(context,id,result)
            Merge(added,incoming.size-added)
        }}
    }
    fun export(title:String,marks:List<Mark>):ByteArray=buildString{
        append(title).append("\nHighlights and notes\n")
        for(mark in marks.sortedWith(compareBy<Mark>{it.span.spine}.thenBy{it.span.paragraph}.thenBy{it.span.start})){
            append("\nSection ").append(mark.span.spine+1).append("\n")
            append(mark.span.exactText).append("\n")
            if(mark.note.isNotBlank())append("Note: ").append(mark.note).append("\n")
        }
    }.toByteArray(Charsets.UTF_8)
}
