package com.quietpixel.readiumlab

import org.readium.r2.shared.ExperimentalReadiumApi
import org.readium.r2.shared.util.Language
import org.readium.r2.shared.util.tokenizer.DefaultTextContentTokenizer
import org.readium.r2.shared.util.tokenizer.TextTokenizer
import org.readium.r2.shared.util.tokenizer.TextUnit

/**
 * Readium 3.4 waits for the engine's completion before requesting the next
 * utterance. Group a few contiguous sentences from the same authored segment
 * so the engine can synthesize the following phrase while audio is playing.
 * Each range is an exact substring of that segment; never combine resources,
 * languages, or split an individual sentence at this layer.
 */
@OptIn(ExperimentalReadiumApi::class)
internal class NarrationPassageTokenizer(language: Language?): TextTokenizer {
    private val sentences = DefaultTextContentTokenizer(TextUnit.Sentence, language)
    override fun tokenize(data:String):List<IntRange> {
        val ranges=sentences.tokenize(data)
        if(ranges.isEmpty())return ranges
        val result=mutableListOf<IntRange>()
        var start=ranges.first().first
        var end=ranges.first().last
        var count=1
        for(next in ranges.drop(1)){
            if(count>=6 || next.last-start+1>1200){
                result.add(start..end)
                start=next.first;count=0
            }
            end=next.last;count++
        }
        result.add(start..end)
        return result
    }
}
