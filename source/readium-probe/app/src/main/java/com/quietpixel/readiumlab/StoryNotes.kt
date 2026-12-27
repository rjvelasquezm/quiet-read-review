package com.quietpixel.readiumlab

import android.content.Context
import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Everything the return page needs for one edition, kept in private no-backup storage:
 * which stretches were read, the reader's pace, and short generated notes. No book text. */
internal class StoryNotes(val trail:ReadingTrail=ReadingTrail(),val notes:List<Note> = emptyList(),val recaps:List<Recap> = emptyList()){
    data class Note(val from:Place,val to:Place,val text:String)
    data class Recap(val upTo:Place,val text:String)
    companion object{
        const val MAX_NOTES=300;const val MAX_RECAPS=12
        private const val LIMIT=512*1024
        private val hash=Regex("[a-f0-9]{64}")
        private fun file(context:Context,id:String):AtomicFile{
            require(hash.matches(id))
            return AtomicFile(File(File(context.noBackupFilesDir,"story-notes").apply{mkdirs()},"$id.json"))
        }
        /** Notes are a convenience that can be made again, so an unreadable file simply starts over. */
        fun read(context:Context,id:String):StoryNotes=runCatching{
            val f=file(context,id);if(!f.baseFile.exists()||f.baseFile.length()>LIMIT)return@runCatching StoryNotes()
            decode(f.openRead().use{it.readBytes()}.decodeToString())
        }.getOrDefault(StoryNotes())
        fun write(context:Context,id:String,value:String){
            val f=file(context,id);val out=f.startWrite()
            try{out.write(value.encodeToByteArray());f.finishWrite(out)}catch(e:Exception){f.failWrite(out);throw e}
        }
        private fun JSONArray.place(i:Int)=Place(getInt(i),getInt(i+1),getInt(i+2)).also{require(it.spine>=0&&it.para>=0&&it.offset>=0)}
        private fun <T> JSONArray.each(f:(JSONArray)->T)=(0 until length()).map{f(getJSONArray(it))}
        fun decode(s:String):StoryNotes{
            val o=JSONObject(s);require(o.getInt("v")==1)
            return StoryNotes(ReadingTrail(o.getJSONArray("read").each{it.place(0) to it.place(3)},o.getDouble("pace")),
                o.getJSONArray("notes").each{Note(it.place(0),it.place(3),it.getString(6).take(600))},
                o.getJSONArray("recaps").each{Recap(it.place(0),it.getString(3).take(600))})
        }
        private fun JSONArray.at(p:Place)=put(p.spine).put(p.para).put(p.offset)
    }
    fun encode()=JSONObject().put("v",1).put("pace",trail.pace)
        .put("read",JSONArray().also{a->trail.ranges.forEach{a.put(JSONArray().at(it.first).at(it.second))}})
        .put("notes",JSONArray().also{a->notes.forEach{a.put(JSONArray().at(it.from).at(it.to).put(it.text))}})
        .put("recaps",JSONArray().also{a->recaps.forEach{a.put(JSONArray().at(it.upTo).put(it.text))}}).toString()
    fun with(note:Note)=StoryNotes(trail,(notes.filterNot{it.from<note.to&&note.from<it.to}+note).sortedBy{it.from}.takeLast(MAX_NOTES),recaps)
    fun with(recap:Recap)=StoryNotes(trail,notes,(recaps.filterNot{it.upTo==recap.upTo}+recap).sortedBy{it.upTo}.takeLast(MAX_RECAPS))
    /** Nothing made from later text may be shown: going back in a book must not reveal it. */
    fun notesBefore(at:Place)=notes.filter{it.to<=at}
    fun recapFor(at:Place)=recaps.lastOrNull{it.upTo<=at}
}
