package com.quietpixel.readiumlab

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.BaseAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView
import androidx.core.widget.doAfterTextChanged

/** Compact native selector for actual publication-supplied navigation, with no automatic jump. */
internal class DestinationPanel(context:Context,private val catalog:BookDestinations.Catalog,
                                private val paper:ReaderStyle.Paper,private val onPick:(BookDestinations.Entry)->Unit):LinearLayout(context){
    private fun dp(n:Int)=Math.round(n*resources.displayMetrics.density)
    private var kind=if(catalog.landmarks.isNotEmpty())BookDestinations.Kind.LANDMARK else BookDestinations.Kind.PAGE
    private var entries:List<BookDestinations.Entry> = emptyList()
    private var busy=false
    private val modeRow=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
    private fun tab(label:String,action:()->Unit)=Button(context).apply{
        text=label;isAllCaps=false;minHeight=dp(48);minWidth=dp(48)
        setTextColor(paper.ink);setOnClickListener{action()}
        modeRow.addView(this,LayoutParams(0,-2,1f))
    }
    val landmarks=tab("Landmarks"){selectKind(BookDestinations.Kind.LANDMARK)}
    val pages=tab("Print pages"){selectKind(BookDestinations.Kind.PAGE)}
    val query=EditText(context).apply{
        hint="Find a label";contentDescription="Find a landmark or printed page label";isSingleLine=true
        textSize=16f;minHeight=dp(48);setTextColor(paper.ink);setHintTextColor(paper.muted)
        filters=arrayOf(android.text.InputFilter.LengthFilter(120));imeOptions=EditorInfo.IME_ACTION_DONE
        setOnEditorActionListener{_,action,_->if(action!=EditorInfo.IME_ACTION_DONE)false else{dismissKeyboard();true}}
    }
    private val label=TextView(context).apply{textSize=14f;setPadding(0,dp(4),0,dp(6));setTextColor(paper.muted);accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
    private val notice=TextView(context).apply{textSize=14f;setTextColor(paper.ink);visibility=GONE;accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
    val list=ListView(context).apply{divider=android.graphics.drawable.ColorDrawable(paper.rule);dividerHeight=dp(1)}
    private val adapter=object:BaseAdapter(){
        override fun getCount()=entries.size
        override fun getItem(position:Int)=entries[position]
        override fun getItemId(position:Int)=position.toLong()
        override fun getView(position:Int,convertView:View?,parent:ViewGroup):View=
            (convertView as? TextView?:TextView(context)).apply{
                text=entries[position].label;contentDescription=entries[position].label
                setTextColor(paper.ink);textSize=17f;minHeight=dp(52);gravity=Gravity.CENTER_VERTICAL
                setPadding(dp(10),dp(8),dp(10),dp(8))
            }
    }
    init{
        orientation=VERTICAL;isFocusableInTouchMode=true;setPadding(dp(16),dp(4),dp(16),dp(6))
        setBackgroundColor(paper.back)
        addView(modeRow,LayoutParams(-1,-2))
        addView(query,LayoutParams(-1,-2));addView(label,LayoutParams(-1,-2));addView(notice,LayoutParams(-1,-2))
        addView(list,LayoutParams(-1,dp(230)));list.adapter=adapter
        list.setOnItemClickListener{_,_,position,_->if(!busy)entries.getOrNull(position)?.let{dismissKeyboard();onPick(it)}}
        query.doAfterTextChanged{if(!busy)refresh()}
        refresh();requestFocus()
    }
    private fun dismissKeyboard(){
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(query.windowToken,0);query.clearFocus();requestFocus()
    }
    private fun selectKind(next:BookDestinations.Kind){
        if(busy||next==kind||catalog.entries(next).isEmpty())return
        kind=next;query.setText("");showNotice("");refresh()
    }
    private fun refresh(){
        entries=BookDestinations.matching(catalog.entries(kind),query.text.toString())
        landmarks.isEnabled=!busy&&kind!=BookDestinations.Kind.LANDMARK&&catalog.landmarks.isNotEmpty()
        pages.isEnabled=!busy&&kind!=BookDestinations.Kind.PAGE&&catalog.pages.isNotEmpty()
        query.isEnabled=!busy;list.isEnabled=!busy
        val heading=if(kind==BookDestinations.Kind.PAGE)"Authored page labels (not calculated locations)" else "Author’s landmarks"
        label.text=heading+"\n"+(if(entries.isEmpty())"No matching labels" else "${entries.size} matches")+
            if(catalog.limited(kind))" · limited source list" else ""
        adapter.notifyDataSetChanged();list.setSelection(0)
    }
    fun busy(value:Boolean){busy=value;refresh()}
    fun showNotice(message:String){notice.text=message;notice.visibility=if(message.isBlank())GONE else VISIBLE}
}
