package com.quietpixel.readiumlab

/** A drag alone is not a seek: only a new rendered page and finger release
 * commit once. Old page callbacks and a cancelled/unchanged drag never seek. */
internal class ManualReadAlongTurn{
    data class Page(val href:String,val index:Int)
    private var origin:Page?=null
    private var latest:Page?=null
    private var dragged=false
    private var released=false
    fun begin(page:Page?){origin=page;latest=page;dragged=false;released=false}
    fun drag(){dragged=true}
    fun update(page:Page):Page?{if(!dragged)return null;latest=page;return take()}
    fun release():Page?{released=true;return take()}
    fun pending()=dragged
    private fun take():Page?{val p=latest;if(!dragged||!released||p==null||p==origin)return null;cancel();return p}
    fun cancel(){origin=null;latest=null;dragged=false;released=false}
}
