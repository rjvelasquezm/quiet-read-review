package com.quietpixel.readiumlab

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Non-destructive library removal. A hidden edition, its local copy and all notes,
 * bookmarks and progress remain byte-for-byte untouched. */
internal object ShelfVisibility{
    private val mutex=Mutex()
    private val hash=Regex("[a-f0-9]{64}")
    private fun prefs(context:Context)=context.getSharedPreferences("quiet-shelf-visibility",Context.MODE_PRIVATE)
    fun hidden(context:Context):Set<String> = prefs(context).getStringSet("hidden",emptySet()).orEmpty().filter{hash.matches(it)}.toSet()
    suspend fun set(context:Context,id:String,hide:Boolean):Boolean=withContext(Dispatchers.IO){mutex.withLock{
        require(hash.matches(id))
        val previous=hidden(context)
        val next=if(hide)previous+id else previous-id
        if(next==previous)return@withLock false
        check(prefs(context).edit().putStringSet("hidden",next).commit()){"Library visibility could not be saved."}
        true
    }}
}
