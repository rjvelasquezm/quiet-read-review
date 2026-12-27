package com.quietpixel.readiumlab

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.RippleDrawable
import android.content.res.ColorStateList
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import androidx.core.widget.doAfterTextChanged
import java.text.Normalizer
import java.util.Locale
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

/** A native, scrollable navigation surface separate from the reading WebView and library.
 * No ambiguous tap zones and no modal alert-list theme dependency. */
internal class ContentsPanel(context:Context,back:()->Unit,private val onSelect:(Int)->Unit,openBookmarks:(()->Unit)?=null):LinearLayout(context){
    data class Row(val label:String,val depth:Int)
    private fun dp(n:Int)=Math.round(n*resources.displayMetrics.density)
    private var paper=ReaderStyle.Paper.PAPER
    private var rows:List<Row> = emptyList()
    private var current=-1
    private var filtered:List<Int> = emptyList()
    val backButton=Button(context).apply{
        text="‹  Back to book";isAllCaps=false;minHeight=dp(48);minimumHeight=dp(48)
        gravity=Gravity.START or Gravity.CENTER_VERTICAL;textSize=16f
        setOnClickListener{dismissKeyboard();back()}
    }
    private val bookmarkButton=Button(context).apply{text="Bookmarks";isAllCaps=false;minHeight=dp(48);setOnClickListener{dismissKeyboard();openBookmarks?.invoke()};visibility=if(openBookmarks!=null)VISIBLE else GONE}
    private val heading=TextView(context).apply{text="Contents";textSize=30f;typeface=Typeface.create("sans-serif-medium",Typeface.NORMAL)}
    private val bookTitle=TextView(context).apply{textSize=16f;maxLines=2;ellipsize=android.text.TextUtils.TruncateAt.END;setPadding(0,dp(6),0,dp(12))}
    private val note=TextView(context).apply{textSize=14f;setPadding(0,0,0,dp(8));accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
    val searchField=EditText(context).apply{
        hint="Find a chapter";contentDescription="Search chapter titles";isSingleLine=true
        minHeight=dp(48);textSize=16f;imeOptions=EditorInfo.IME_ACTION_DONE
        inputType=android.text.InputType.TYPE_CLASS_TEXT
        filters=arrayOf(android.text.InputFilter.LengthFilter(120))
        setOnEditorActionListener{_,action,_->
            if(action!=EditorInfo.IME_ACTION_DONE)false else{
                dismissKeyboard();true
            }
        }
    }
    val clearSearch=Button(context).apply{
        text="Clear";contentDescription="Clear chapter search";isAllCaps=false
        minHeight=dp(48);minWidth=dp(48);setOnClickListener{searchField.setText("")}
        visibility=GONE
    }
    private val resultCount=TextView(context).apply{
        textSize=13f;setPadding(0,dp(4),0,dp(6));visibility=GONE
        accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE
    }
    val chapterList=ListView(context).apply{dividerHeight=dp(1);isVerticalScrollBarEnabled=true}
    private val adapter=object:BaseAdapter(){
        override fun getCount()=filtered.size
        override fun getItem(position:Int)=rows[filtered[position]]
        override fun getItemId(position:Int)=filtered[position].toLong()
        override fun getView(position:Int,convertView:View?,parent:ViewGroup):View{
            val original=filtered[position]
            val row=rows[original]
            return (convertView as? TextView?:TextView(context)).apply{
                val isCurrent=original==current
                text=row.label+(if(isCurrent)"  ·  Current" else "")
                contentDescription=if(isCurrent)row.label+", current chapter" else row.label
                textSize=17f;minHeight=dp(56);gravity=Gravity.START or Gravity.CENTER_VERTICAL
                setPadding(dp(10+row.depth.coerceIn(0,3)*16),dp(10),dp(10),dp(10))
                setTextColor(paper.ink)
                typeface=Typeface.create("sans-serif",if(isCurrent)Typeface.BOLD else Typeface.NORMAL)
                background=ColorDrawable(if(isCurrent)paper.rule else paper.back)
            }
        }
    }
    init{
        orientation=VERTICAL;isFocusableInTouchMode=true;setPadding(dp(18),dp(8),dp(18),dp(12))
        val top=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
        top.addView(backButton,LayoutParams(0,-2,1f));top.addView(bookmarkButton,LayoutParams(-2,-2))
        addView(top,LayoutParams(-1,-2))
        addView(heading,LayoutParams(-1,-2).apply{topMargin=dp(14)})
        addView(bookTitle,LayoutParams(-1,-2))
        addView(note,LayoutParams(-1,-2))
        val search=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
        search.addView(searchField,LayoutParams(0,-2,1f));search.addView(clearSearch,LayoutParams(-2,-2))
        addView(search,LayoutParams(-1,-2));addView(resultCount,LayoutParams(-1,-2))
        addView(chapterList,LayoutParams(-1,0,1f))
        chapterList.adapter=adapter
        chapterList.setOnItemClickListener{_,_,position,_->filtered.getOrNull(position)?.let{
            dismissKeyboard();onSelect(it)
        }}
        searchField.doAfterTextChanged{filter(it?.toString().orEmpty())}
        appearance(paper)
    }
    fun show(title:String,entries:List<Row>,currentIndex:Int,authored:Boolean){
        rows=entries.toList();current=currentIndex.takeIf{it in rows.indices}?:-1;bookTitle.text=title;bookTitle.contentDescription=title
        notice(when{entries.isEmpty()->"No navigable book sections were found.";!authored->"This book has no authored contents. Showing its reading order.";else->""})
        searchField.setText("")
        requestFocus()
        filter("",true)
    }
    private fun dismissKeyboard(){
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(searchField.windowToken,0)
        searchField.clearFocus();requestFocus()
    }
    private fun normalize(value:String)=Normalizer.normalize(value,Normalizer.Form.NFD)
        .replace(Regex("\\p{M}+"),"").lowercase(Locale.ROOT).trim()
    private fun filter(text:String,initial:Boolean=false){
        val q=normalize(text)
        val tokens=q.split(Regex("\\s+")).filter{it.isNotEmpty()}
        filtered=if(tokens.isEmpty())rows.indices.toList() else rows.indices.filter{index->
            val label=normalize(rows[index].label)
            tokens.all{it in label}
        }
        clearSearch.visibility=if(text.isBlank())GONE else VISIBLE
        resultCount.visibility=if(q.isBlank())GONE else VISIBLE
        resultCount.text=if(filtered.isEmpty())"No matching sections" else if(filtered.size==1)"1 matching section" else "${filtered.size} matching sections"
        adapter.notifyDataSetChanged()
        val position=if(initial||q.isEmpty())filtered.indexOf(current).coerceAtLeast(0) else 0
        chapterList.setSelection(position)
    }
    fun notice(message:String){note.text=message;note.visibility=if(message.isBlank())GONE else VISIBLE}
    fun appearance(palette:ReaderStyle.Paper){
        paper=palette;setBackgroundColor(palette.back)
        heading.setTextColor(palette.ink);bookTitle.setTextColor(palette.muted);note.setTextColor(palette.muted);resultCount.setTextColor(palette.muted)
        searchField.setTextColor(palette.ink);searchField.setHintTextColor(palette.muted);clearSearch.setTextColor(palette.ink)
        backButton.setTextColor(palette.ink);bookmarkButton.setTextColor(palette.ink)
        val ripple=ColorStateList.valueOf(if(palette==ReaderStyle.Paper.NIGHT)0x33ffffff else 0x22000000)
        backButton.background=RippleDrawable(ripple,ColorDrawable(palette.back),null)
        bookmarkButton.background=RippleDrawable(ripple,ColorDrawable(palette.back),null)
        clearSearch.background=RippleDrawable(ripple,ColorDrawable(palette.back),null)
        chapterList.divider=ColorDrawable(palette.rule);chapterList.dividerHeight=dp(1)
        adapter.notifyDataSetChanged()
    }
}
