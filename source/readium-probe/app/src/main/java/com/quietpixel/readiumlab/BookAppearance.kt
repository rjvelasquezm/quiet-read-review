package com.quietpixel.readiumlab

import android.content.Context
import org.json.JSONObject

/** Appearance settings are explicit and local. A book override is a snapshot of all reader
 * controls for that exact immutable EPUB edition, not a change to its content or global defaults. */
internal object BookAppearance{
    private const val GLOBAL="quiet-appearance"
    private const val OVERRIDES="quiet-book-appearance"
    private val valid=Regex("[a-f0-9]{64}")
    private val keys=setOf("face","paper","size","author","margin","leading","scroll","alignment","paragraph","hyphens","brightness")
    data class Effective(val style:ReaderStyle,val overrideId:String?)
    fun global(context:Context,scale:Float=context.resources.configuration.fontScale):ReaderStyle{
        val defaults=ReaderStyle.defaults(scale)
        val p=context.getSharedPreferences(GLOBAL,Context.MODE_PRIVATE)
        return runCatching{
            ReaderStyle.restore(p.getString("face",defaults.face().name),p.getString("paper",defaults.paper().name),
                p.getInt("size",defaults.sizePercent()),p.getBoolean("author",true),
                p.getString("margin",null),p.getString("leading",null),p.getBoolean("scroll",false),
                p.getString("alignment",null),p.getString("paragraph",null),p.getBoolean("hyphens",false),p.getInt("brightness",0),p.getString("weight",null))
        }.getOrDefault(defaults)
    }
    fun saveGlobal(context:Context,style:ReaderStyle){
        check(context.getSharedPreferences(GLOBAL,Context.MODE_PRIVATE).edit()
            .putString("face",style.face().name).putString("paper",style.paper().name)
            .putInt("size",style.sizePercent()).putBoolean("author",style.authorLayout())
            .putString("margin",style.margin().name).putString("leading",style.leading().name)
            .putBoolean("scroll",style.scroll()).putString("alignment",style.alignment().name)
            .putString("paragraph",style.paragraph().name).putBoolean("hyphens",style.hyphens())
            .putInt("brightness",style.brightnessPercent()).putString("weight",style.weight().name).commit()){"Appearance settings could not be saved."}
    }
    fun encode(style:ReaderStyle)=JSONObject().put("face",style.face().name).put("paper",style.paper().name)
        .put("size",style.sizePercent()).put("author",style.authorLayout()).put("margin",style.margin().name)
        .put("leading",style.leading().name).put("scroll",style.scroll()).put("alignment",style.alignment().name)
        .put("paragraph",style.paragraph().name).put("hyphens",style.hyphens()).put("brightness",style.brightnessPercent()).put("weight",style.weight().name)
    /** Fail closed at the backup boundary. ReaderStyle otherwise clamps invalid settings. */
    fun decode(data:JSONObject):ReaderStyle{
        require(data.keys().asSequence().toSet().let{it==keys||it==keys+"weight"}){"Invalid book appearance keys."}
        fun str(key:String):String{val v=data.get(key);require(v is String);return v}
        fun number(key:String):Int{val v=data.get(key);require(v is Int);return v}
        fun bool(key:String):Boolean{val v=data.get(key);require(v is Boolean);return v}
        val size=number("size");val brightness=number("brightness")
        require(size in 90..220&&(brightness==0||brightness in 15..100))
        return ReaderStyle(ReaderStyle.Face.valueOf(str("face")),ReaderStyle.Paper.valueOf(str("paper")),size,bool("author"),
            ReaderStyle.Margin.valueOf(str("margin")),ReaderStyle.Leading.valueOf(str("leading")),bool("scroll"),
            ReaderStyle.Alignment.valueOf(str("alignment")),ReaderStyle.Paragraph.valueOf(str("paragraph")),bool("hyphens"),brightness,if(data.has("weight"))ReaderStyle.Weight.valueOf(str("weight"))else ReaderStyle.Weight.PUBLISHER)
    }
    @Synchronized fun getOverride(context:Context,id:String):ReaderStyle?{
        require(valid.matches(id))
        val p=context.getSharedPreferences(OVERRIDES,Context.MODE_PRIVATE)
        return runCatching{p.getString(id,null)?.let{if(it.length<=2048)decode(JSONObject(it))else null}}.getOrNull()
    }
    fun effective(context:Context,id:String?):Effective{
        val style=id?.let{getOverride(context,it)}
        return if(style==null)Effective(global(context),null)else Effective(style,id)
    }
    @Synchronized fun saveOverride(context:Context,id:String,style:ReaderStyle){
        require(valid.matches(id))
        check(context.getSharedPreferences(OVERRIDES,Context.MODE_PRIVATE).edit().putString(id,encode(style).toString()).commit()){"Book appearance could not be saved."}
    }
    @Synchronized fun clearOverride(context:Context,id:String){
        require(valid.matches(id))
        check(context.getSharedPreferences(OVERRIDES,Context.MODE_PRIVATE).edit().remove(id).commit()){"Book appearance could not be cleared."}
    }
    /** Also preserves an unreadable existing record rather than silently replacing it. */
    @Synchronized fun restoreIfAbsent(context:Context,id:String,style:ReaderStyle):Boolean{
        require(valid.matches(id))
        val p=context.getSharedPreferences(OVERRIDES,Context.MODE_PRIVATE)
        if(p.contains(id))return false
        saveOverride(context,id,style);return true
    }
}
