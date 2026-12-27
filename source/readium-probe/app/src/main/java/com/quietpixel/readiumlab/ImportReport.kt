package com.quietpixel.readiumlab

/** Local per-file outcomes, including duplicate and hidden editions. Compact summary
 * keeps the shelf usable; the explicit detail action can show all up to 20 files. */
internal data class ImportReport(val items:List<Item>){
    enum class Status(val label:String){ADDED("Added"),DUPLICATE("Already in library"),FAILED("Not imported")}
    data class Item(val file:String,val title:String?,val status:Status,val detail:String?)
    init{require(items.size<=20)}
    private fun safe(value:String)=value.replace(Regex("[\\p{Cc}\\p{Cf}]+")," ").trim().take(240)
    fun summary()="${items.count{it.status==Status.ADDED}} added · ${items.count{it.status==Status.DUPLICATE}} already in library · ${items.count{it.status==Status.FAILED}} not imported"
    fun details()=items.mapIndexed{index,item->
        val title=item.title?.let(::safe)?.takeIf{it.isNotBlank()}?:safe(item.file)
        val label=title.ifBlank{"Selected file ${index+1}"}
        val file=safe(item.file).takeIf{it.isNotBlank()&&it!=label}
        listOfNotNull("${index+1}. ${item.status.label}: $label",file?.let{"File: $it"},item.detail?.let(::safe)).joinToString("\n")
    }.joinToString("\n\n")
}
