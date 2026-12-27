package com.quietpixel.readiumlab

import android.content.Context
import org.json.JSONObject

/** Only explicit local, portable reading preferences. Do not backup account
 * credentials, device voice consent, identifiers, AI history, or arbitrary preferences. */
internal object BackupSettings{
    private data class Field(val group:String,val key:String,val valid:(Any)->Boolean)
    private fun option(group:String,key:String,vararg values:String)=Field(group,key){it is String&&it in values}
    private fun range(group:String,key:String,range:IntRange)=Field(group,key){it is Int&&it in range}
    private fun bool(group:String,key:String)=Field(group,key){it is Boolean}
    private const val A="quiet-appearance"
    private const val N="quiet-narration"
    private val fields=listOf(
        option(A,"face",*ReaderStyle.Face.values().map{it.name}.toTypedArray()),
        option(A,"paper",*ReaderStyle.Paper.values().map{it.name}.toTypedArray()),
        range(A,"size",90..220),bool(A,"author"),
        option(A,"margin",*ReaderStyle.Margin.values().map{it.name}.toTypedArray()),
        option(A,"leading",*ReaderStyle.Leading.values().map{it.name}.toTypedArray()),
        bool(A,"scroll"),option(A,"alignment",*ReaderStyle.Alignment.values().map{it.name}.toTypedArray()),
        option(A,"paragraph",*ReaderStyle.Paragraph.values().map{it.name}.toTypedArray()),bool(A,"hyphens"),
        option(A,"weight",*ReaderStyle.Weight.values().map{it.name}.toTypedArray()),
        Field(A,"brightness"){it is Int&&(it==0||it in 15..100)},
        Field(A,"estimate-wpm"){it is Int&&it in ReadingExtent.speeds},
        range(N,"speed",70..160),range(N,"speaker",0..9),
        option(N,"language",*NarrationSettings.LanguageChoice.values().map{it.name}.toTypedArray()),
        option("quiet-library","shelf-sort","RECENT","TITLE","AUTHOR","PROGRESS","IMPORTED"),
        option("quiet-library","shelf-layout","LIST","GRID"))
    fun capture(context:Context):JSONObject=JSONObject().also{out->
        for(field in fields){
            val value=context.getSharedPreferences(field.group,Context.MODE_PRIVATE).all[field.key]?:continue
            if(field.valid(value))out.put(field.key,value)
        }
    }
    fun validate(data:JSONObject){
        for(key in data.keys()){
            val field=fields.singleOrNull{it.key==key}?:error("Unexpected backup setting.")
            require(field.valid(data.get(key))){"Invalid backup setting."}
        }
    }
    fun apply(context:Context,data:JSONObject){
        validate(data)
        for(group in fields.groupBy{it.group}){
            val edit=context.getSharedPreferences(group.key,Context.MODE_PRIVATE).edit()
            for(field in group.value)if(data.has(field.key))when(val value=data.get(field.key)){
                is Int->edit.putInt(field.key,value)
                is Boolean->edit.putBoolean(field.key,value)
                is String->edit.putString(field.key,value)
            }
            check(edit.commit()){"Reading settings could not be saved."}
        }
    }
}
