package com.quietpixel.readiumlab

import org.readium.r2.shared.publication.Locator

/** Never match a bookmark just because its chapter or printed percentage is the same. */
internal object BookmarkPlace {
    fun same(a:Locator,b:Locator)=a.href==b.href&&a.locations==b.locations&&a.text==b.text
    fun find(marks:List<FixtureJournal.Mark>,locator:Locator?)=locator?.let{loc->marks.firstOrNull{same(it.locator,loc)}}
    fun name(locator:Locator,index:Int):String{
        val quote=locator.text.highlight?.trim()?.takeIf{it.isNotBlank()}
        return quote?.take(100)?:locator.title?.trim()?.takeIf{it.isNotBlank()}?.let{"$it · Bookmark $index"}?:"Bookmark $index"
    }
}
