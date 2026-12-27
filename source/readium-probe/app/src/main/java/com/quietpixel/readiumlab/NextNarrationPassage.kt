package com.quietpixel.readiumlab

import org.readium.navigator.media.tts.TtsNavigator
import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.content.Content
import org.readium.r2.shared.publication.services.content.TextContentTokenizer
import org.readium.r2.shared.publication.services.content.content
import org.readium.r2.shared.util.Language

/** Best-effort forecast from the same public content API and tokenizer used by Readium.
 * No playback or position changes. The engine can consume a forecast only when the
 * real next request and all voice settings match exactly. Bound work to a handful
 * of authored elements; return nothing if the exact current utterance is not found. */
@OptIn(ExperimentalReadiumApi::class)
internal object NextNarrationPassage {
    data class Forecast(val text:String,val language:Language?)
    suspend fun find(publication:Publication, location:TtsNavigator.Location, settings:LocalSettings):Forecast? {
        val anchor=location.utteranceLocator
        if(location.utterance.isBlank())return null
        val iterator=publication.content(anchor)?.iterator()?:return null
        val tokenizer=TextContentTokenizer(language=settings.language, overrideContentLanguage=settings.overrideContentLanguage,
            textTokenizerFactory={NarrationPassageTokenizer(it)})
        var found=false
        repeat(10){
            val element=iterator.nextOrNull()?:return null
            for(token in tokenizer.tokenize(element)){
                val candidates=when(token){
                    is Content.TextElement->token.segments.map{Triple(it.text,it.language,it.locator)}
                    is Content.TextualElement->listOfNotNull(token.text?.let{Triple(it,null,token.locator)})
                    else->emptyList()
                }
                for((text,lang,locator) in candidates){
                    if(text.isBlank())continue
                    if(found){
                        val resolved=(if(settings.overrideContentLanguage)settings.language else lang?:settings.language)?.locale?.language?:"en"
                        if(runCatching{SpeechSegments.narration(text,resolved)}.getOrNull()?.isEmpty()==true)continue
                        return Forecast(text,lang)
                    }
                    if(locator.href==anchor.href && text==location.utterance && locator.text==anchor.text)found=true
                }
            }
        }
        return null
    }
}
