package com.quietpixel.readiumlab

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.drawable.ColorDrawable
import android.graphics.Typeface
import android.text.InputFilter
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.*

/** Native search independent of publisher HTML. Query never leaves the app. */
internal class BookSearchPanel(context:Context,back:()->Unit,onQuery:(String)->Unit,onSelect:(Int)->Unit):LinearLayout(context){
    private fun dp(n:Int)=Math.round(n*resources.displayMetrics.density)
    private var palette=ReaderStyle.Paper.PAPER
    private var hits:List<BookSearch.Hit> = emptyList()
    val backButton=Button(context).apply{text="‹  Back to book";isAllCaps=false;gravity=Gravity.START or Gravity.CENTER_VERTICAL
        setOnClickListener{hideKeyboard();back()}}
    private val heading=TextView(context).apply{text="Find in book";textSize=26f;typeface=Typeface.DEFAULT_BOLD}
    val query=EditText(context).apply{hint="Word or phrase";isSingleLine=true;imeOptions=EditorInfo.IME_ACTION_SEARCH
        filters=arrayOf(InputFilter.LengthFilter(120));textSize=16f;contentDescription="Search words or phrase"}
    val search=Button(context).apply{text="Find";isAllCaps=false;minWidth=dp(64)}
    private val note=TextView(context).apply{textSize=14f;setPadding(0,dp(8),0,dp(8));accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
    val list=ListView(context).apply{dividerHeight=dp(1)}
    private val adapter=object:BaseAdapter(){
        override fun getCount()=hits.size
        override fun getItem(position:Int)=hits[position]
        override fun getItemId(position:Int)=position.toLong()
        override fun getView(position:Int,convertView:View?,parent:ViewGroup):View{
            val item=hits[position]
            return (convertView as? TextView?:TextView(context)).apply{
                text=item.section+"\n"+item.excerpt
                textSize=16f;setPadding(dp(12),dp(14),dp(12),dp(14));minHeight=dp(64)
                setTextColor(palette.ink);setBackgroundColor(palette.back)
            }
        }
    }
    init{
        orientation=VERTICAL;setPadding(dp(18),dp(8),dp(18),dp(12))
        addView(backButton,LayoutParams(-1,dp(48)))
        addView(heading,LayoutParams(-1,-2))
        val row=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
        row.addView(query,LayoutParams(0,dp(56),1f));row.addView(search,LayoutParams(-2,dp(56)))
        addView(row,LayoutParams(-1,-2));addView(note,LayoutParams(-1,-2));addView(list,LayoutParams(-1,0,1f))
        list.adapter=adapter
        fun submit(){hideKeyboard();onQuery(query.text.toString())}
        search.setOnClickListener{submit()}
        query.setOnEditorActionListener{_,action,_->if(action==EditorInfo.IME_ACTION_SEARCH){submit();true}else false}
        list.setOnItemClickListener{_,_,position,_->if(position in hits.indices){hideKeyboard();onSelect(position)}}
        reset()
        appearance(palette)
    }
    private fun hideKeyboard(){(context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(query.windowToken,0);query.clearFocus()}
    fun reset(){query.setText("");results(emptyList(),"Search the text of this book. Results may include later chapters.")}
    fun results(items:List<BookSearch.Hit>,message:String){hits=items.toList();notice(message);adapter.notifyDataSetChanged();list.setSelection(0)}
    fun notice(message:String){note.text=message}
    fun appearance(p:ReaderStyle.Paper){
        palette=p;setBackgroundColor(p.back)
        heading.setTextColor(p.ink);note.setTextColor(p.muted);query.setTextColor(p.ink);query.setHintTextColor(p.muted)
        query.backgroundTintList=ColorStateList.valueOf(p.rule);search.setTextColor(p.ink);backButton.setTextColor(p.ink)
        search.backgroundTintList=ColorStateList.valueOf(p.rule);backButton.backgroundTintList=ColorStateList.valueOf(p.rule)
        list.divider=ColorDrawable(p.rule);list.dividerHeight=dp(1);adapter.notifyDataSetChanged()
    }
}
