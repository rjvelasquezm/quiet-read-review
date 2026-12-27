package com.quietpixel.readiumlab

/** Book-specific search traversal. The original detour remains separate;
 * advancing results never overwrites the place the reader came from. */
internal class SearchTraversal{
    data class State(val bookId:String,val query:String,val hits:List<BookSearch.Hit>,val truncated:Boolean,val selected:Int?=null){
        fun hit(index:Int)=hits.getOrNull(index)
        fun adjacent(delta:Int):Int?{
            val i=selected?:return null
            return (i+delta).takeIf{delta in listOf(-1,1)&&it in hits.indices}
        }
    }
    private var state:State?=null
    fun current(bookId:String?)=state?.takeIf{it.bookId==bookId}
    fun set(id:String,query:String,result:BookSearch.Result){state=State(id,query,result.hits.toList(),result.truncated)}
    fun select(id:String,index:Int):Boolean{
        val current=current(id)?:return false
        if(current.hit(index)==null)return false
        state=current.copy(selected=index);return true
    }
    fun clear(){state=null}
}
