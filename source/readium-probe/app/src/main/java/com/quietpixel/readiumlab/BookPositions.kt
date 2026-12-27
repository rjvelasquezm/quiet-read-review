package com.quietpixel.readiumlab

import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.positions

/** Readium locations are edition-relative, not physical printed pages. */
internal class BookPositions private constructor(val entries:List<Locator>){
    companion object{
        suspend fun read(pub:Publication):BookPositions{
            val local=pub.readingOrder.map{it.href.toString().substringBefore('#')}.toSet()
            return BookPositions(pub.positions().filter{it.href.toString().substringBefore('#') in local&&
                it.locations.totalProgression?.let{p->p.isFinite()&&p in 0.0..1.0}==true}
                .sortedBy{it.locations.totalProgression})
        }
    }
    /** Binary search on the sorted authored locations. Equal-distance ties retain the earliest location. */
    fun nearestProgressIndex(p:Double):Int?{
        if(entries.isEmpty()||!p.isFinite())return null
        fun progression(i:Int)=entries[i].locations.totalProgression!!
        fun lowerBound(value:Double):Int{
            var lo=0;var hi=entries.size
            while(lo<hi){
                val mid=lo+(hi-lo)/2
                if(progression(mid)<value)lo=mid+1 else hi=mid
            }
            return lo
        }
        val right=lowerBound(p)
        if(right==0)return 0
        val left=right-1
        if(right<entries.size&&kotlin.math.abs(progression(right)-p)<kotlin.math.abs(progression(left)-p))return right
        return lowerBound(progression(left))
    }
    fun indexFor(cursor:Locator?):Int?{
        if(cursor==null||entries.isEmpty())return null
        val p=cursor.locations.totalProgression
        if(p!=null&&p.isFinite())return nearestProgressIndex(p)
        val href=cursor.href.toString().substringBefore('#')
        val matching=entries.indices.filter{entries[it].href.toString().substringBefore('#')==href}
        return matching.minByOrNull{kotlin.math.abs((entries[it].locations.progression?:0.0)-(cursor.locations.progression?:0.0))}
    }
    fun target(index:Int)=entries.getOrNull(index)
    fun labelAt(index:Int):String{
        val target=target(index)?:return "Location unavailable"
        return "Location ${index+1} of ${entries.size} · ${kotlin.math.round(target.locations.totalProgression!!*100).toInt()}%"
    }
    fun label(cursor:Locator?):String{
        val i=indexFor(cursor)?:return "Location unavailable"
        val fraction=cursor?.locations?.totalProgression?.takeIf{it.isFinite()&&it in 0.0..1.0}
            ?:entries[i].locations.totalProgression!!
        return "Location ${i+1} of ${entries.size} · ${kotlin.math.round(fraction*100).toInt()}%"
    }
}
