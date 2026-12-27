package com.quietpixel.readiumlab

import java.text.Normalizer
import java.util.Locale

/** Search only title/author, exact per-edition key. Blank queries do no text
 * normalization. Nonblank queries fold once; cached haystacks are invalidated
 * when the actual title or author changes or an edition leaves the shelf. */
internal class ShelfSearchIndex(
    private val fold:(String)->String=ShelfSearchIndex.Companion::normalize
){
    private data class Cached(val title:String,val author:String,val folded:String)
    private val cache=mutableMapOf<String,Cached>()
    fun retain(ids:Set<String>){cache.keys.retainAll(ids)}
    fun tokens(term:String):List<String>{
        if(term.isBlank())return emptyList()
        return fold(term.trim()).split(spaces).filter{it.isNotBlank()}
    }
    fun matches(id:String,title:String,author:String,tokens:List<String>):Boolean{
        if(tokens.isEmpty())return true
        val old=cache[id]
        val item=if(old!=null&&old.title==title&&old.author==author)old else
            Cached(title,author,fold("$title $author")).also{cache[id]=it}
        return tokens.all{it in item.folded}
    }
    companion object{
        private val marks=Regex("\\p{M}+")
        private val spaces=Regex("\\s+")
        fun normalize(value:String)=Normalizer.normalize(value,Normalizer.Form.NFD)
            .replace(marks,"").lowercase(Locale.ROOT)
    }
}
