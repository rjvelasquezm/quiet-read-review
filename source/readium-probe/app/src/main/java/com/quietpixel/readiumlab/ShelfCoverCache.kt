package com.quietpixel.readiumlab

import android.graphics.Bitmap
import android.util.LruCache

/** Activity-thread cache. Bulk row snapshots never move offscreen entries to MRU.
 * Remember only which exact immutable editions have previously produced a cover. */
internal class ShelfCoverCache(private val capacity:Int=48){
    private val decoded=LruCache<String,Bitmap>(capacity)
    private val known=mutableSetOf<String>()
    private var visible:Set<String> = emptySet()
    private val failed=mutableSetOf<String>()
    fun viewport(ids:Set<String>){
        // Bound even an unusually tall display; never thrash >capacity visible requests.
        val next=ids.take(capacity).toSet()
        if(next!=visible){failed.clear();visible=next}
        touchVisible()
    }
    private fun touchVisible(){for(id in visible)decoded.get(id)}
    fun record(id:String,bitmap:Bitmap){
        known.add(id)
        touchVisible()
        decoded.put(id,bitmap)
    }
    fun snapshot():Map<String,Bitmap> = decoded.snapshot()
    fun missing():List<String>{
        val cached=decoded.snapshot()
        return visible.filter{it in known&&it !in cached&&it !in failed}
    }
    fun repair(id:String,bitmap:Bitmap?):Boolean{
        if(id !in visible||id !in known)return false
        if(bitmap==null){failed.add(id);return false}
        record(id,bitmap);return true
    }
    fun clearViewport(){visible=emptySet();failed.clear()}
}
