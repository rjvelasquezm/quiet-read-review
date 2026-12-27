package com.quietpixel.readiumlab

import org.readium.r2.shared.publication.Locator

/** The exact leading quote anchors one visual page; the full spoken phrase is
 * separately decorated. No synthetic timing or inferred spoken words. */
internal object SpokenAnchor {
    fun leading(locator:Locator):Locator {
        val text=locator.text.highlight?:return locator
        if(text.isBlank())return locator
        var end=minOf(text.length,48)
        if(end<text.length){
            while(end>0&&!text[end].isWhitespace())end--
            if(end==0){
                // A long unbroken token needs its full text to avoid cutting a grapheme.
                return locator
            }
        }
        while(end>0&&text[end-1].isWhitespace())end--
        if(end==0)return locator
        val remainder=text.substring(end)
        // The real prefix of the spoken range is reliable context. Readium 3.4's
        // TextContentTokenizer may duplicate the final character in external
        // after-context, so do not use that suffix for the navigation anchor.
        return locator.copy(text=locator.text.copy(
            highlight=text.substring(0,end),
            before=locator.text.before?.takeLast(50),
            after=remainder.take(50).takeIf{it.isNotEmpty()}))
    }
}

internal class ReadAlongGesture {
    private var origin:Pair<Float,Float>?=null
    fun down(x:Float,y:Float){origin=x to y}
    fun moved(x:Float,y:Float,slop:Float):Boolean {
        val start=origin?:return false
        val dx=x-start.first
        val dy=y-start.second
        if(dx*dx+dy*dy<=slop*slop)return false
        origin=null
        return true
    }
    fun cancel(){origin=null}
}
