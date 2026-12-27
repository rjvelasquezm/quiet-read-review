package com.quietpixel.readiumlab

import org.readium.r2.shared.publication.Locator

/** Location scrubbing and endpoint buttons preview a real edition-relative position.
 * Nothing commits unless a target is explicitly selected and the user confirms Go. */
internal class LocationPreview(private val positions:BookPositions,private val original:Locator?){
    val initial=positions.indexFor(original)?:0
    private var selected:Int?=null
    val cursor:Locator? get()=selected?.let(positions::target)?:original?:positions.target(initial)
    fun select(index:Int):Boolean{
        if(positions.target(index)==null)return false
        selected=index;numericRequest=null;return true
    }
    enum class InputUnit { LOCATION, PERCENT }
    val selectedIndex:Int? get()=selected
    var numericRequest:String?=null
        private set
    fun clearSelection(){selected=null;numericRequest=null}
    /** Strict, bounded typed input. Invalid or blank input invalidates a previous preview. */
    fun selectInput(raw:String,unit:InputUnit):Boolean{
        clearSelection()
        val text=raw.trim()
        if(text.length !in 1..12 || positions.entries.isEmpty())return false
        val index=when(unit){
            InputUnit.LOCATION -> {
                if(!text.matches(Regex("[0-9]+")))return false
                val n=text.toIntOrNull()?:return false
                if(n !in 1..positions.entries.size)return false
                n-1
            }
            InputUnit.PERCENT -> {
                if(!text.matches(Regex("[0-9]+([.,][0-9]{1,2})?")))return false
                val n=text.replace(',','.').toDoubleOrNull()?:return false
                if(n !in 0.0..100.0)return false
                when(n){
                    0.0->0
                    100.0->positions.entries.lastIndex
                    else->positions.nearestProgressIndex(n/100)?:return false
                }
            }
        }
        selected=index
        if(unit==InputUnit.PERCENT)numericRequest="Nearest available reading location to ${text}%"
        return true
    }
    fun commitTarget():Locator?=selected?.let(positions::target)
}
