package com.quietpixel.readiumlab

import org.readium.r2.shared.publication.Locator

/** Never match a bookmark just because its chapter or printed percentage is the same. */
internal object BookmarkPlace {
    fun same(a:Locator,b:Locator)=a.href==b.href&&a.locations==b.locations&&a.text==b.text
    fun find(marks:List<FixtureJournal.Mark>,locator:Locator?)=locator?.let{loc->marks.firstOrNull{same(it.locator,loc)}}
    private fun plain(s:String)=s.replace(Regex("[\\s\\u00A0]+")," ")
    /** Also recognises a bookmark saved for the whole paragraph now at the top of the page, as
     * earlier versions did. For the reader's own page only; backups compare exact places. */
    fun onPage(marks:List<FixtureJournal.Mark>,locator:Locator?):FixtureJournal.Mark?{
        find(marks,locator)?.let{return it}
        val word=locator?.text?.highlight?.takeIf{it.isNotBlank()}?:return null
        val near=listOf(plain(word+locator.text.after.orEmpty().take(40)).trim(),plain(locator.text.before.orEmpty().takeLast(40)+word).trim()).filter{it.length>=20}
        return marks.firstOrNull{m->m.locator.href==locator.href&&m.locator.text.after==null&&
            m.locator.text.highlight?.takeIf{it.length>word.length+20}?.let{h->val p=plain(h);near.any{it in p}}==true}
    }
    fun name(locator:Locator,index:Int):String{
        // An exact place is a single word; its line is a better name.
        val quote=locator.text.highlight?.let{h->if(h.length<30)plain(h+locator.text.after.orEmpty()) else h}?.trim()?.takeIf{it.isNotBlank()}
        return quote?.take(100)?:locator.title?.trim()?.takeIf{it.isNotBlank()}?.let{"$it · Bookmark $index"}?:"Bookmark $index"
    }
}
