package com.quietpixel.readiumlab

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.text.Normalizer
import java.util.Locale

/** User-assigned library organization keyed solely to the immutable edition.
 * None of these states are inferred from reading behavior, time, or account data. */
internal object ShelfOrganization{
    private const val PREFS="quiet-shelf-organization"
    const val MAX_COLLECTIONS=8
    private val valid=Regex("[a-f0-9]{64}")
    enum class Status(val label:String){UNMARKED("Unmarked"),TO_READ("To read"),READING("Reading"),FINISHED("Finished")}
    data class State(val favorite:Boolean=false,val status:Status=Status.UNMARKED,val collections:List<String> = emptyList())
    fun name(raw:String):String?{
        if(raw.length>120||raw.any{Character.isISOControl(it)||Character.getType(it)==Character.FORMAT.toInt()})return null
        val normalized=Normalizer.normalize(raw,Normalizer.Form.NFC).trim().replace(Regex("\\s+")," ")
        return normalized.takeIf{it.isNotBlank()&&it.length<=40}
    }
    fun key(name:String)=name.lowercase(Locale.ROOT)
    fun validate(state:State):State{
        require(state.collections.size<=MAX_COLLECTIONS){"Choose up to $MAX_COLLECTIONS collections per book."}
        val names=state.collections.map{requireNotNull(name(it)){"Collection names must be 1–40 characters."}}
        require(names.map(::key).distinct().size==names.size){"Repeated collection name."}
        return state.copy(collections=names.sortedWith(compareBy<String>{key(it)}.thenBy{it}))
    }
    fun encode(state:State):JSONObject{
        val checked=validate(state)
        return JSONObject().put("favorite",checked.favorite).put("status",checked.status.name).put("collections",JSONArray(checked.collections))
    }
    fun decode(data:JSONObject):State{
        require(data.keys().asSequence().toSet()==setOf("favorite","status","collections"))
        val favorite=data.get("favorite");val status=data.get("status")
        require(favorite is Boolean&&status is String)
        val array=data.getJSONArray("collections");require(array.length()<=MAX_COLLECTIONS)
        val names=(0 until array.length()).map{i->val v=array.get(i);require(v is String&&name(v)==v);v}
        return validate(State(favorite,Status.valueOf(status),names))
    }
    private fun prefs(context:Context)=context.getSharedPreferences(PREFS,Context.MODE_PRIVATE)
    private fun fromRaw(value:Any?):State=runCatching{
        if(value is String&&value.length<=2048)decode(JSONObject(value))else State()
    }.getOrDefault(State())
    @Synchronized fun get(context:Context,id:String):State{
        require(valid.matches(id));return fromRaw(prefs(context).all[id])
    }
    @Synchronized fun snapshot(context:Context,ids:List<String>):Map<String,State>{
        val all=prefs(context).all
        return ids.filter(valid::matches).associateWith{fromRaw(all[it])}
    }
    @Synchronized fun save(context:Context,id:String,state:State){
        require(valid.matches(id))
        val checked=validate(state)
        val p=prefs(context).edit()
        if(checked==State())p.remove(id)else p.putString(id,encode(checked).toString())
        check(p.commit()){"Library organization could not be saved."}
    }
    @Synchronized fun restoreIfAbsent(context:Context,id:String,state:State):Boolean{
        require(valid.matches(id))
        if(prefs(context).contains(id))return false
        save(context,id,state);return true
    }
    fun names(states:Collection<State>):List<String> = states.flatMap{it.collections}
        .sortedWith(compareBy<String>{key(it)}.thenBy{it}).distinctBy(::key)
    fun withCollection(state:State,raw:String,known:List<String>):State{
        val entered=name(raw)?:error("Use a collection name of 1–40 plain characters.")
        if(state.collections.any{key(it)==key(entered)})return state
        val canonical=known.firstOrNull{key(it)==key(entered)}?:entered
        return validate(state.copy(collections=state.collections+canonical))
    }
}
