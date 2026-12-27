package com.quietpixel.readiumlab

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*

/** Mark list and per-mark removal remain native even for publisher-styled EPUBs. */
internal class BookmarkPanel(context:Context,back:()->Unit,private val open:(String)->Unit,private val remove:(String)->Unit):LinearLayout(context){
    private fun dp(n:Int)=Math.round(n*resources.displayMetrics.density)
    private var paper=ReaderStyle.Paper.PAPER
    private var marks:List<FixtureJournal.Mark> = emptyList()
    val backButton=Button(context).apply{text="‹  Back to book";isAllCaps=false;gravity=Gravity.START or Gravity.CENTER_VERTICAL;setOnClickListener{back()}}
    private val heading=TextView(context).apply{text="Bookmarks";textSize=26f;typeface=Typeface.DEFAULT_BOLD}
    private val note=TextView(context).apply{textSize=14f;setPadding(0,dp(8),0,dp(12));accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
    val list=ListView(context)
    private val adapter=object:BaseAdapter(){
        override fun getCount()=marks.size
        override fun getItem(position:Int)=marks[position]
        override fun getItemId(position:Int)=position.toLong()
        override fun getView(position:Int,convertView:View?,parent:ViewGroup):View{
            val mark=marks[position]
            val row=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL;minimumHeight=dp(64);setPadding(0,dp(3),0,dp(3))}
            val label=Button(context).apply{
                text=mark.label;isAllCaps=false;gravity=Gravity.START or Gravity.CENTER_VERTICAL;minHeight=dp(56)
                setTextColor(paper.ink);textSize=16f;setOnClickListener{open(mark.id)}
                backgroundTintList=ColorStateList.valueOf(paper.back)
                contentDescription="Open bookmark ${mark.label}"
            }
            val delete=Button(context).apply{
                text="Remove";isAllCaps=false;textSize=13f;minHeight=dp(48);minWidth=dp(48)
                setTextColor(paper.ink);backgroundTintList=ColorStateList.valueOf(paper.rule)
                contentDescription="Remove bookmark ${mark.label}";setOnClickListener{remove(mark.id)}
            }
            row.addView(label,LayoutParams(0,-2,1f));row.addView(delete,LayoutParams(-2,-2))
            return row
        }
    }
    init{
        orientation=VERTICAL;setPadding(dp(16),dp(8),dp(16),dp(12))
        addView(backButton,LayoutParams(-1,dp(48)));addView(heading,LayoutParams(-1,-2));addView(note,LayoutParams(-1,-2))
        addView(list,LayoutParams(-1,0,1f));list.adapter=adapter
        appearance(paper)
    }
    fun show(items:List<FixtureJournal.Mark>){
        val next=items.toList().asReversed()
        notice(if(items.isEmpty())"No bookmarks yet. Tap Mark while reading to save your place." else "${items.size} saved places")
        if(marks!=next){marks=next;adapter.notifyDataSetChanged()}
    }
    fun notice(message:String){note.text=message}
    fun appearance(value:ReaderStyle.Paper){
        paper=value;setBackgroundColor(value.back);heading.setTextColor(value.ink);note.setTextColor(value.muted);backButton.setTextColor(value.ink)
        backButton.backgroundTintList=ColorStateList.valueOf(value.rule)
        list.divider=ColorDrawable(value.rule);list.dividerHeight=dp(1);adapter.notifyDataSetChanged()
    }
}
