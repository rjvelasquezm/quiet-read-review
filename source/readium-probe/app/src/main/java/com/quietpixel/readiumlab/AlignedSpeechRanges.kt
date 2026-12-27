package com.quietpixel.readiumlab

/** Events advance only from decoder-derived word marks and real audio head.
 * Group a few words for calm highlighting; force an event at an observed page
 * start if the actual mapped word exists, without cutting the PCM or revoicing. */
internal object AlignedSpeechRanges {
    data class Event(val start:Int,val end:Int,val frame:Int,val page:Int?)
    fun events(source:String,segment:SpeechSegments.Segment,marks:List<SpeechAlignment.Mark>,
               points:List<PageSpeechBoundary>,seekOffset:Int=segment.start()):List<Event>{
        val pageStarts=points.mapNotNull{p->PageSpeechMatch.find(source,p)?.let{raw->SpeechAlignment.spokenOffset(source,raw) to (raw to p.page)}}.toMap()
        val mapped=marks.filter{segment.start()+it.start()>=seekOffset&&segment.start()+it.start()<segment.end()}
        if(mapped.isEmpty())return emptyList()
        val chosen=mutableListOf<Int>()
        var lastIndex=-7
        for(i in mapped.indices){
            val offset=segment.start()+mapped[i].start()
            if(i==0||i-lastIndex>=7||pageStarts.containsKey(offset)){chosen.add(i);lastIndex=i}
        }
        return chosen.mapIndexed{index,i->
            val m=mapped[i];val word=segment.start()+m.start();val page=pageStarts[word];val offset=page?.first?:word
            // A page-start quote can be four words. Keep enough exact source
            // context to identify it without navigating to guessed progression.
            val following=mapped.getOrNull(chosen.getOrNull(index+1)?:mapped.size)
            val desiredEnd=following?.let{segment.start()+it.start()}?:segment.end()
            val quoteEnd=segment.start()+mapped[minOf(i+3,mapped.lastIndex)].end()
            val end=if(page!=null)maxOf(quoteEnd,desiredEnd)else desiredEnd
            Event(offset,end.coerceIn(offset+1,segment.end()),m.frame(),page?.second)
        }
    }
}
