package com.quietpixel.readiumlab

import android.content.Context
import android.graphics.Typeface
import android.graphics.Bitmap
import android.graphics.drawable.BitmapDrawable
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import android.widget.EditText
import androidx.core.widget.doAfterTextChanged
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** Independent native shelf, never inside or behind the EPUB WebView.
 * The import action exists before disk loading and survives an empty or failed library. */
internal class LibraryPanel(context:Context,private val select:(String)->Unit,
                            importFiles:()->Unit, resume:()->Unit,reload:()->Unit, private val manage:((Entry,Boolean)->Unit)?=null, backup:(()->Unit)?=null, private val organize:((Entry)->Unit)?=null, notebook:(()->Unit)?=null, private val viewportChanged:((Set<String>)->Unit)?=null):LinearLayout(context){
    data class Entry(val id:String,val title:String,val sample:Boolean=false,val author:String="",
                     val percent:Int?=null,val lastRead:Long=0,val cover:Bitmap?=null,val hidden:Boolean=false,val organization:ShelfOrganization.State=ShelfOrganization.State(),val importedAt:Long=0)
    private var all:List<Entry> = emptyList()
    private var hasSnapshot=false
    private val searchIndex=ShelfSearchIndex()
    private var currentId:String?=null
    private var loadingMetadata=false
    val searchField=EditText(context).apply{
        hint="Search title or author";isSingleLine=true;textSize=16f;contentDescription="Search your library"
        maxLines=1;setPadding(dp(12),dp(7),dp(12),dp(7));filters=arrayOf(android.text.InputFilter.LengthFilter(120))
    }
    private val filterNotice=TextView(context).apply{textSize=13f;setPadding(0,dp(6),0,dp(6))}
    private var shownIds:List<String> = emptyList()
    private var shownColumns=1
    private val bookRows=mutableMapOf<String,Button>()
    private val entryRows=mutableMapOf<String,LinearLayout>()
    private val actions=mutableMapOf<String,Button>()
    private enum class ShelfLayout{LIST,GRID}
    private var shelfLayout=loadLayout()
    private val organizationActions=mutableMapOf<String,Button>()
    private var showingHidden=false
    private enum class FilterKind{ALL,FAVORITES,STATUS,COLLECTION}
    private data class Filter(val kind:FilterKind,val label:String,val status:ShelfOrganization.Status?=null,val collection:String?=null)
    private val allFilter=Filter(FilterKind.ALL,"All books")
    private var filter=allFilter
    val filterButton=button("All books"){
        val options=buildList{
            add(allFilter);add(Filter(FilterKind.FAVORITES,"Favorites"))
            for(state in listOf(ShelfOrganization.Status.TO_READ,ShelfOrganization.Status.READING,ShelfOrganization.Status.FINISHED))
                add(Filter(FilterKind.STATUS,state.label,status=state))
            ShelfOrganization.names(all.filterNot{it.hidden||it.sample}.map{it.organization}).forEach{
                add(Filter(FilterKind.COLLECTION,it,collection=ShelfOrganization.key(it)))
            }
        }
        QuietDialogs.builder(context,paper).setTitle("Show in library")
            .setSingleChoiceItems(options.map{it.label}.toTypedArray(),options.indexOf(filter)){dialog,index->
                filter=options[index];dialog.dismiss();render()
            }.setNegativeButton("Cancel",null).show()
    }.apply{maxLines=1;ellipsize=android.text.TextUtils.TruncateAt.END;visibility=if(organize==null)GONE else VISIBLE}

    private enum class Sort(val label:String){RECENT("Recent"),TITLE("Title"),AUTHOR("Author"),PROGRESS("Progress"),IMPORTED("Imported")}
    private var sort=runCatching{Sort.valueOf(context.getSharedPreferences("quiet-library",Context.MODE_PRIVATE).getString("shelf-sort","RECENT")!!)}.getOrDefault(Sort.RECENT)
    val hiddenButton=button("Hidden books"){showingHidden=!showingHidden;filter=allFilter;searchField.setText("");render()}
    val sortButton=button("Sort · ${sort.label}"){
        val choices=Sort.values()
        QuietDialogs.builder(context,paper).setTitle("Sort library").setSingleChoiceItems(choices.map{it.label}.toTypedArray(),choices.indexOf(sort)){dialog,index->
            sort=choices[index];context.getSharedPreferences("quiet-library",Context.MODE_PRIVATE).edit().putString("shelf-sort",sort.name).apply()
            dialog.dismiss();render()
        }.show()
    }
    private fun loadLayout()=runCatching{
        ShelfLayout.valueOf(context.getSharedPreferences("quiet-library",Context.MODE_PRIVATE).getString("shelf-layout","LIST")!!)
    }.getOrDefault(ShelfLayout.LIST)
    val layoutButton=button("▦"){
        shelfLayout=if(shelfLayout==ShelfLayout.LIST)ShelfLayout.GRID else ShelfLayout.LIST
        context.getSharedPreferences("quiet-library",Context.MODE_PRIVATE).edit().putString("shelf-layout",shelfLayout.name).apply()
        resetLayout();render()
        scroll.post{scroll.scrollTo(0,0)}
    }.apply{
        gravity=Gravity.CENTER;textSize=20f;minWidth=dp(48);minimumWidth=dp(48)
        setPadding(0,0,0,0)
    }
    private fun layoutLabel(){
        layoutButton.text=if(shelfLayout==ShelfLayout.LIST)"▦"else"☰"
        val label=if(shelfLayout==ShelfLayout.LIST)"Switch to cover grid"else"Switch to list"
        layoutButton.contentDescription=label;layoutButton.tooltipText=label
    }
    private fun resetLayout(){
        shownIds=emptyList();shownColumns=1
        rows.removeAllViews();bookRows.clear();entryRows.clear();actions.clear();organizationActions.clear()
    }
    private fun columnCount():Int{
        if(shelfLayout==ShelfLayout.LIST)return 1
        val measured=width.takeIf{it>0}?.let{it/resources.displayMetrics.density}
        return if((measured?:resources.configuration.screenWidthDp.toFloat())>=600f)3 else 2
    }
    override fun onSizeChanged(w:Int,h:Int,oldw:Int,oldh:Int){
        super.onSizeChanged(w,h,oldw,oldh)
        if(shelfLayout==ShelfLayout.GRID&&columnCount()!=shownColumns)post{if(columnCount()!=shownColumns)render()}
    }
    private fun dp(n:Int)=Math.round(n*resources.displayMetrics.density)
    private val heading=TextView(context).apply{text="Library";textSize=30f;typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)}
    val importButton=button("Import EPUB",importFiles)
    val notesButton=button("Notes",notebook?:{}).apply{visibility=if(notebook==null)GONE else VISIBLE;contentDescription="Export selected books’ highlights and notes"}
    private val backupButton=button("Backup",backup?:{}).apply{visibility=if(backup==null)GONE else VISIBLE}
    val resumeButton=button("Return to book",resume)
    private val retryButton=button("Refresh library",reload)
    private var latestImport:ImportReport?=null
    val reportButton=button("Import details"){
        latestImport?.let{report->
            QuietDialogs.builder(context,paper).setTitle("Import details")
                .setMessage(report.details()).setPositiveButton("Close",null).show()
        }
    }.apply{visibility=GONE}
    private val message=TextView(context).apply{textSize=15f;setPadding(0,dp(8),0,dp(8));accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
    private val rows=LinearLayout(context).apply{orientation=VERTICAL}
    private val scroll=ScrollView(context).apply{isFillViewport=false;addView(rows)}
    private var paper=ReaderStyle.Paper.PAPER
    private var lastViewport:Set<String>?=null
    private val viewportTask=Runnable{publishViewport()}
    // Native layout/scroll events only; no per-frame polling or guessed row indices.
    private fun queueViewport(){
        if(viewportChanged==null)return
        removeCallbacks(viewportTask)
        post(viewportTask)
    }
    private fun publishViewport(){
        if(!isAttachedToWindow||!isShown||width<=0||height<=0)return
        val clip=android.graphics.Rect()
        val visible=linkedSetOf<String>()
        if(scroll.getGlobalVisibleRect(clip)){
            // Use the actual clipped row rectangles (works for list and grid).
            val rect=android.graphics.Rect()
            for(id in shownIds){
                val row=bookRows[id]?:continue
                if(row.getGlobalVisibleRect(rect)&&android.graphics.Rect.intersects(clip,rect))visible.add(id)
            }
        }
        if(lastViewport==visible)return
        lastViewport=visible
        viewportChanged?.invoke(visible)
    }
    fun resetViewport(){
        removeCallbacks(viewportTask);lastViewport=null
    }
    fun refreshViewport(){resetViewport();queueViewport()}
    override fun onLayout(changed:Boolean,l:Int,t:Int,r:Int,b:Int){
        super.onLayout(changed,l,t,r,b)
        queueViewport()
    }
    override fun onDetachedFromWindow(){
        resetViewport()
        super.onDetachedFromWindow()
    }

    init{
        orientation=VERTICAL;setPadding(dp(20),dp(14),dp(20),dp(16))
        val top=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
        top.addView(heading,LayoutParams(0,-2,1f));top.addView(layoutButton,LayoutParams(dp(48),dp(52)));top.addView(backupButton,LayoutParams(-2,-2))
        addView(top,LayoutParams(-1,-2))
        if(notebook==null)addView(importButton,LayoutParams(-1,-2).apply{topMargin=dp(14)})
        else{
            val primary=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
            primary.addView(importButton,LayoutParams(0,-2,2f));primary.addView(notesButton,LayoutParams(0,-2,1f))
            addView(primary,LayoutParams(-1,-2).apply{topMargin=dp(14)})
        }
        addView(resumeButton,LayoutParams(-1,-2));resumeButton.visibility=GONE
        addView(searchField,LayoutParams(-1,dp(52)).apply{topMargin=dp(6)})
        addView(filterNotice,LayoutParams(-1,-2))
        val tools=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
        tools.addView(sortButton,LayoutParams(0,-2,1f));tools.addView(filterButton,LayoutParams(0,-2,1f));tools.addView(hiddenButton,LayoutParams(0,-2,1f))
        addView(tools,LayoutParams(-1,-2));hiddenButton.visibility=GONE
        searchField.doAfterTextChanged{render()}
        addView(message,LayoutParams(-1,-2));addView(reportButton,LayoutParams(-1,-2))
        addView(retryButton,LayoutParams(-1,-2));retryButton.visibility=GONE
        addView(scroll,LayoutParams(-1,0,1f))
        scroll.setOnScrollChangeListener{_,_,_,_,_->queueViewport()}
        isFocusableInTouchMode=true;requestFocus()
        appearance(paper)
    }
    private fun button(label:String,action:()->Unit)=Button(context).apply{
        text=label;isAllCaps=false;textSize=16f;gravity=Gravity.CENTER_VERTICAL or Gravity.START
        minHeight=dp(52);minimumHeight=dp(52)
        setPadding(dp(14),dp(8),dp(14),dp(8));setOnClickListener{
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)?.hideSoftInputFromWindow(searchField.windowToken,0)
            searchField.clearFocus()
            action()
        }
    }
    // Inline feedback belongs to the most recent explicit operation. A discovery
    // result may update rows independently, but cannot overwrite a newer message.
    private var noticeRevision=0L
    fun noticeTicket():Long=noticeRevision
    fun notice(text:String,retry:Boolean=false){
        ++noticeRevision
        message.text=text;retryButton.visibility=if(retry)VISIBLE else GONE
    }
    fun noticeIfCurrent(ticket:Long,text:String,retry:Boolean=false):Boolean{
        if(ticket!=noticeRevision)return false
        notice(text,retry)
        return true
    }
    fun importReport(report:ImportReport?){
        latestImport=report
        reportButton.visibility=if(report==null)GONE else VISIBLE
        if(report!=null){
            showingHidden=false;filter=allFilter;searchField.setText("");render()
            reportButton.text="Import details (${report.items.size})"
            notice(report.summary(),false)
        }
    }
    fun canResume(value:Boolean,title:String?=null,percent:Int?=null){
        resumeButton.text=if(title==null)"Return to book" else "Continue reading\n"+title+(percent?.let{" · $it%"}?:"")
        resumeButton.visibility=if(value)VISIBLE else GONE
    }
    fun busy(value:Boolean){importButton.isEnabled=!value;backupButton.isEnabled=!value;notesButton.isEnabled=!value}
    fun reloadSort(){
        sort=runCatching{Sort.valueOf(context.getSharedPreferences("quiet-library",Context.MODE_PRIVATE).getString("shelf-sort","RECENT")!!)}.getOrDefault(Sort.RECENT)
        val layout=loadLayout()
        if(layout!=shelfLayout){shelfLayout=layout;resetLayout()}
        render()
    }
    fun books(entries:List<Entry>,current:String?,loading:Boolean=false){
        // Explicit sort/filter/layout/appearance events have their own render path.
        // Identical shelf snapshots should not rebuild labels and drawables.
        if(hasSnapshot&&all==entries&&currentId==current&&loadingMetadata==loading)return
        hasSnapshot=true
        all=entries.toList();currentId=current;loadingMetadata=loading
        searchIndex.retain(all.mapTo(mutableSetOf()){it.id})
        render()
    }
    private fun render(){
        val titles=all.groupingBy{it.title}.eachCount()
        val term=searchField.text.toString().trim()
        val tokens=searchIndex.tokens(term)
        val hiddenCount=all.count{it.hidden}
        if(hiddenCount==0)showingHidden=false
        hiddenButton.text=if(showingHidden)"‹  Back to library" else "Hidden books ($hiddenCount)"
        hiddenButton.visibility=if(hiddenCount>0)VISIBLE else GONE
        filterButton.text=if(showingHidden)"Hidden" else filter.label
        filterButton.contentDescription=if(showingHidden)"Hidden books view" else "Library filter: "+filter.label
        filterButton.isEnabled=!showingHidden
        val candidates=all.filter{entry->
            entry.hidden==showingHidden&&(showingHidden||when(filter.kind){
                FilterKind.ALL->true
                FilterKind.FAVORITES->!entry.sample&&entry.organization.favorite
                FilterKind.STATUS->!entry.sample&&entry.organization.status==filter.status
                FilterKind.COLLECTION->!entry.sample&&entry.organization.collections.any{ShelfOrganization.key(it)==filter.collection}
            })
        }
        val primary=when(sort){
            Sort.RECENT->compareByDescending<Entry>{it.lastRead}
            Sort.TITLE->compareBy<Entry>{it.title.lowercase(java.util.Locale.ROOT)}
            Sort.AUTHOR->compareBy<Entry>{it.author.isBlank()}.thenBy{it.author.lowercase(java.util.Locale.ROOT)}
            Sort.PROGRESS->compareByDescending<Entry>{it.percent?:-1}
            Sort.IMPORTED->compareByDescending<Entry>{it.importedAt}
        }
        sortButton.text="Sort · ${sort.label}"
        val matches=if(tokens.isEmpty())candidates else candidates.filter{searchIndex.matches(it.id,it.title,it.author,tokens)}
        val filtered=matches.sortedWith(
            compareBy<Entry>{it.sample}.then(primary).thenBy{it.title.lowercase(java.util.Locale.ROOT)}.thenBy{it.id})
        filterNotice.text=when{
            all.isEmpty()->""
            filtered.isEmpty()&&loadingMetadata&&term.isNotBlank()->"Looking up book authors…"
            filtered.isEmpty()->"No matching books"
            term.isBlank()->"${candidates.size} books · "+if(showingHidden)"hidden, not deleted" else if(filter.kind!=FilterKind.ALL)filter.label else sort.label.lowercase(java.util.Locale.ROOT)+" order"
            else->"${filtered.size} matches"
        }
        val ids=filtered.map{it.id}
        val columns=columnCount()
        val grid=columns>1
        val geometryChanged=shownColumns!=columns
        if(geometryChanged){
            // A list card and a cover tile have different child hierarchy; rebuild only when layout changes.
            rows.removeAllViews();shownIds=emptyList();bookRows.clear();entryRows.clear();actions.clear();organizationActions.clear()
        }
        val changed=shownIds!=ids||geometryChanged
        val oldScroll=scroll.scrollY
        if(changed){rows.removeAllViews();shownIds=ids;shownColumns=columns}
        layoutLabel()
        val shownSet=ids.toSet()
        bookRows.keys.retainAll(shownSet);entryRows.keys.retainAll(shownSet);actions.keys.retainAll(shownSet);organizationActions.keys.retainAll(shownSet)
        for(entry in filtered){
            val first=entry.title+(if((titles[entry.title]?:0)>1)" · "+entry.id.take(6) else "")
            val organization=entry.organization
            val collections=organization.collections.take(2).joinToString(", ")+(if(organization.collections.size>2)" +${organization.collections.size-2}"else "")
            val detail=listOfNotNull(entry.author.takeIf{it.isNotBlank()},entry.percent?.let{"$it%"},
                if(organization.favorite)"Favorite" else null,organization.status.label.takeIf{organization.status!=ShelfOrganization.Status.UNMARKED},
                collections.takeIf{it.isNotBlank()},if(entry.id==currentId)"Current" else if(entry.sample)"Sample" else null).joinToString(" · ")
            val label=SpannableStringBuilder(first).apply{
                setSpan(StyleSpan(Typeface.BOLD),0,length,Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if(detail.isNotBlank())append("\n").append(detail)
            }
            val row=bookRows.getOrPut(entry.id){button(first){if(!showingHidden)select(entry.id)}}
            row.isEnabled=!showingHidden
            row.apply{
                tag=entry.id;text=label;contentDescription=label.toString()
                minHeight=dp(if(grid)220 else 76);minimumHeight=dp(if(grid)220 else 76)
                if(grid){
                    gravity=Gravity.CENTER;textSize=14f;maxLines=4;ellipsize=android.text.TextUtils.TruncateAt.END
                    minWidth=0;minimumWidth=0;setPadding(dp(7),dp(9),dp(7),dp(7))
                }
                setCompoundDrawablesRelative(null,null,null,null)
                if(entry.cover!=null){
                    val drawable=BitmapDrawable(resources,entry.cover)
                    val scale=minOf(dp(if(grid)94 else 56).toFloat()/entry.cover.width,dp(if(grid)116 else 76).toFloat()/entry.cover.height)
                    drawable.setBounds(0,0,(entry.cover.width*scale).toInt().coerceAtLeast(1),(entry.cover.height*scale).toInt().coerceAtLeast(1))
                    compoundDrawablePadding=dp(if(grid)8 else 16)
                    if(grid)setCompoundDrawablesRelative(null,drawable,null,null)else setCompoundDrawablesRelative(drawable,null,null,null)
                }else if(grid){
                    val placeholder=android.graphics.drawable.GradientDrawable().apply{
                        setColor(paper.rule);setCornerRadius(dp(4).toFloat());setBounds(0,0,dp(70),dp(100))
                        setStroke(dp(1),paper.muted)
                    }
                    compoundDrawablePadding=dp(8);setCompoundDrawablesRelative(null,placeholder,null,null)
                }
            }
            val container=entryRows.getOrPut(entry.id){LinearLayout(context).apply{
                gravity=Gravity.CENTER_VERTICAL
                orientation=if(grid)VERTICAL else HORIZONTAL
                if(grid)setPadding(dp(3),dp(3),dp(3),dp(3))
                addView(row,if(grid)LayoutParams(-1,dp(236))else LayoutParams(0,-2,1f))
                val actionBar=if(grid)LinearLayout(context).apply{orientation=HORIZONTAL;gravity=Gravity.CENTER_VERTICAL}else this
                if(organize!=null&&!entry.sample){
                    val action=button("⋯"){all.firstOrNull{it.id==entry.id}?.let(organize)}
                    action.minWidth=dp(48);action.minimumWidth=dp(48);action.gravity=Gravity.CENTER
                    action.setPadding(0,0,0,0);action.textSize=20f
                    organizationActions[entry.id]=action
                    actionBar.addView(action,if(grid)LayoutParams(0,dp(52),1f)else LayoutParams(dp(48),dp(52)))
                }
                if(manage!=null&&!entry.sample){
                    val action=button("Hide"){all.firstOrNull{it.id==entry.id}?.let{manage.invoke(it,!it.hidden)}}
                    action.textSize=13f;action.gravity=Gravity.CENTER;action.minWidth=dp(48);actions[entry.id]=action
                    if(grid){action.setPadding(dp(4),0,dp(4),0);action.maxLines=1;action.ellipsize=android.text.TextUtils.TruncateAt.END}
                    actionBar.addView(action,if(grid)LayoutParams(0,dp(52),1f)else LayoutParams(-2,-2))
                }
                if(grid&&actionBar.childCount>0)addView(actionBar,LayoutParams(-1,dp(52)))
            }}
            organizationActions[entry.id]?.contentDescription="Organize "+entry.title
            actions[entry.id]?.apply{text=if(entry.hidden)"Restore" else "Hide";contentDescription=(if(entry.hidden)"Restore " else "Hide ")+entry.title}
            if(changed&&!grid){
                rows.addView(container,LayoutParams(-1,-2))
                rows.addView(View(context).apply{tag="rule"},LayoutParams(-1,dp(1)))
            }
        }
        if(changed&&grid){
            for(group in filtered.chunked(columns)){
                val line=LinearLayout(context).apply{orientation=HORIZONTAL;gravity=Gravity.TOP}
                for(entry in group){
                    val container=entryRows.getValue(entry.id)
                    (container.parent as? android.view.ViewGroup)?.removeView(container)
                    line.addView(container,LayoutParams(0,-2,1f).apply{setMargins(dp(3),dp(3),dp(3),dp(3))})
                }
                repeat(columns-group.size){line.addView(android.widget.Space(context),LayoutParams(0,1,1f).apply{setMargins(dp(3),dp(3),dp(3),dp(3))})}
                rows.addView(line,LayoutParams(-1,-2))
            }
        }
        if(changed)scroll.post{scroll.scrollTo(0,if(geometryChanged)0 else oldScroll)}
        appearance(paper)
    }
    fun appearance(value:ReaderStyle.Paper){
        paper=value;setBackgroundColor(value.back);heading.setTextColor(value.ink);message.setTextColor(value.muted)
        searchField.setTextColor(value.ink);searchField.setHintTextColor(value.muted)
        searchField.backgroundTintList=ColorStateList.valueOf(value.rule);filterNotice.setTextColor(value.muted)
        fun style(b:Button){
            b.setTextColor(value.ink)
            val ripple=ColorStateList.valueOf(if(value==ReaderStyle.Paper.NIGHT)0x33ffffff else 0x22000000)
            b.background=RippleDrawable(ripple,ColorDrawable(if(b===importButton)value.rule else value.back),null)
        }
        style(layoutButton);style(backupButton);style(importButton);style(notesButton);style(resumeButton);style(reportButton);style(retryButton);style(hiddenButton);style(sortButton);style(filterButton);bookRows.values.forEach{style(it)};actions.values.forEach{style(it)};organizationActions.values.forEach{style(it)}
        if(shelfLayout==ShelfLayout.GRID){
            for(container in entryRows.values){
                container.background=android.graphics.drawable.GradientDrawable().apply{setColor(value.back);setCornerRadius(dp(5).toFloat());setStroke(dp(1),value.rule)}
            }
            for(entry in all.filter{it.cover==null}){
                (bookRows[entry.id]?.compoundDrawablesRelative?.get(1) as? android.graphics.drawable.GradientDrawable)?.apply{setColor(value.rule);setStroke(dp(1),value.muted)}
            }
        }
        for(i in 0 until rows.childCount){val child=rows.getChildAt(i);if(child.tag=="rule")child.setBackgroundColor(value.rule)}
    }
}
