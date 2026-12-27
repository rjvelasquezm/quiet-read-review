package com.quietpixel.readiumlab

/** Session-local, bounded exact-context cache survives a page seek or pause.
 * Full PCM/timing is cached, not a suffix, and cannot satisfy another book,
 * language, voice, pace, backend or differing exact text. No disk or network. */
internal class ContextAudioCache(private val maxBytes:Long=24L*1024*1024,private val maxEntries:Int=12) {
    data class Key(val bookId:String,val source:String,val language:String,val speed:Float,val speaker:Int,val backend:LocalBackend)
    private val entries=LinkedHashMap<Key,SupertonicNarrator.Clip>(16,.75f,true)
    private var bytes=0L
    private var book:String?=null
    private fun size(clip:SupertonicNarrator.Clip)=clip.samples.size*2L+clip.marks.size*24L
    @Synchronized fun adopt(id:String){if(book!=id){entries.clear();bytes=0;book=id}}
    @Synchronized fun get(k:Key):SupertonicNarrator.Clip?=if(k.bookId==book)entries[k]else null
    @Synchronized fun put(k:Key,clip:SupertonicNarrator.Clip){
        if(k.bookId!=book||size(clip)>maxBytes||clip.marks.isEmpty())return
        entries.remove(k)?.let{bytes-=size(it)}
        entries[k]=clip;bytes+=size(clip)
        while(entries.size>maxEntries||bytes>maxBytes){val first=entries.entries.iterator();val e=first.next();bytes-=size(e.value);first.remove()}
    }
    @Synchronized fun clear(){entries.clear();bytes=0;book=null}
}
