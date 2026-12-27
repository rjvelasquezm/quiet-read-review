package com.quietpixel.readiumlab

import android.content.Context
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.Language

/** User-selected local narration settings. No voice is ever downloaded or activated by changing a preference. */
@OptIn(ExperimentalReadiumApi::class)
enum class LocalBackend{BUNDLED,DEVICE_OFFLINE}

@OptIn(ExperimentalReadiumApi::class)
internal data class NarrationSettings(val speedHundredths:Int=100,val speaker:Int=0,val language:LanguageChoice=LanguageChoice.AUTO,val backend:LocalBackend=LocalBackend.BUNDLED){
    enum class LanguageChoice(val label:String,val code:String?){AUTO("Book language (English/Spanish)",null),ENGLISH("English","en"),SPANISH("Spanish","es")}
    init{require(speedHundredths in 70..160&&speaker in 0..9)}
    val speed:Float get()=speedHundredths/100f
    val speedLabel:String get()=java.lang.String.format(java.util.Locale.ROOT,"%.2f×",speed).replace(Regex("0×$"),"×")
    val voiceLabel:String get()=if(backend==LocalBackend.BUNDLED)"Voice ${speaker+1}" else "Installed device voice"
    fun preferences()=LocalPreferences(language.code?.let{Language(it)},speed,speaker,language!=LanguageChoice.AUTO,backend)
    fun save(context:Context){
        check(context.getSharedPreferences("quiet-narration",Context.MODE_PRIVATE).edit()
            .putInt("speed",speedHundredths).putInt("speaker",speaker).putString("language",language.name).putString("backend",backend.name).commit()){"Could not save narration settings."}
    }
    companion object{
        fun load(context:Context):NarrationSettings{
            val pref=context.getSharedPreferences("quiet-narration",Context.MODE_PRIVATE)
            return NarrationSettings(pref.getInt("speed",100).coerceIn(70,160),pref.getInt("speaker",0).coerceIn(0,9),
                runCatching{LanguageChoice.valueOf(pref.getString("language","AUTO")!!)}.getOrDefault(LanguageChoice.AUTO),
                runCatching{LocalBackend.valueOf(pref.getString("backend","BUNDLED")!!)}.getOrDefault(LocalBackend.BUNDLED))
        }
    }
}
