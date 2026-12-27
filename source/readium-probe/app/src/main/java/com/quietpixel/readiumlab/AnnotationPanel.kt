package com.quietpixel.readiumlab

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.*
import androidx.core.widget.doAfterTextChanged
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.EditorInfo
import java.text.Normalizer
import java.util.Locale

/** Local notebook, with direct open/edit/remove actions separated from each other. */
internal class AnnotationPanel(context:Context,back:()->Unit,export:()->Unit,
    private val open:(String)->Unit,private val edit:(String)->Unit,private val remove:(String)->Unit):LinearLayout(context){
    private fun dp(n:Int)=Math.round(n*resources.displayMetrics.density)
    private var paper=ReaderStyle.Paper.PAPER
    private data class Indexed(val mark:Annotations.Mark,val search:String)
    private var all:List<Annotations.Mark> = emptyList()
    private var indexed:List<Indexed> = emptyList()
    private var marks:List<Annotations.Mark> = emptyList()
    private var filter=0
    private val accents=Regex("\\p{M}+")
    private val words=Regex("\\s+")
    val backButton=Button(context).apply{text="‹  Back to book";isAllCaps=false;setOnClickListener{dismissKeyboard();back()}}
    val exportButton=Button(context).apply{text="Export all";contentDescription="Export all highlights and notes in this book";isAllCaps=false;setOnClickListener{dismissKeyboard();export()}}
    private val title=TextView(context).apply{text="Highlights & notes";textSize=26f;typeface=Typeface.DEFAULT_BOLD}
    private val note=TextView(context).apply{textSize=14f;setPadding(0,dp(8),0,dp(10));accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
    val query=EditText(context).apply{
        hint="Find notes or passages";contentDescription="Search this book’s notes and highlights";isSingleLine=true
        minHeight=dp(48);textSize=16f;imeOptions=EditorInfo.IME_ACTION_DONE
        filters=arrayOf(android.text.InputFilter.LengthFilter(120))
        setOnEditorActionListener{_,action,_->if(action!=EditorInfo.IME_ACTION_DONE)false else{dismissKeyboard();true}}
    }
    val filterPicker=Spinner(context).apply{
        contentDescription="Filter notebook entries"
        minimumHeight=dp(48)
        adapter=object:ArrayAdapter<String>(context,android.R.layout.simple_spinner_item,listOf("All entries","With notes","Highlights only")){
            override fun getView(position:Int,convertView:View?,parent:ViewGroup):View=
                super.getView(position,convertView,parent).also{(it as? TextView)?.setTextColor(paper.ink)}
            override fun getDropDownView(position:Int,convertView:View?,parent:ViewGroup):View=
                super.getDropDownView(position,convertView,parent).also{it.setBackgroundColor(paper.back);(it as? TextView)?.setTextColor(paper.ink)}
        }.apply{setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)}
        setSelection(0)

    }
    val clearQuery=Button(context).apply{
        text="Clear";contentDescription="Clear notebook search";isAllCaps=false;minHeight=dp(48);minWidth=dp(48);visibility=GONE
        setOnClickListener{query.setText("")}
    }
    val list=ListView(context)
    private val adapter=object:BaseAdapter(){
        override fun getCount()=marks.size
        override fun getItem(position:Int)=marks[position]
        override fun getItemId(position:Int)=position.toLong()
        override fun getView(position:Int,convertView:View?,parent:ViewGroup):View{
            val item=marks[position]
            val column=LinearLayout(context).apply{orientation=VERTICAL;setPadding(dp(8),dp(10),dp(8),dp(8))}
            column.addView(TextView(context).apply{text=item.span.exactText;setTextColor(paper.ink);textSize=17f;maxLines=5;ellipsize=android.text.TextUtils.TruncateAt.END})
            if(item.note.isNotBlank())column.addView(TextView(context).apply{text=item.note;setTextColor(paper.muted);textSize=15f;maxLines=4;ellipsize=android.text.TextUtils.TruncateAt.END;setPadding(0,dp(8),0,0)})
            val actions=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
            fun action(label:String,description:String,onClick:()->Unit){
                actions.addView(Button(context).apply{text=label;isAllCaps=false;textSize=14f;minHeight=dp(48);minimumHeight=dp(48)
                    contentDescription=description;backgroundTintList=ColorStateList.valueOf(paper.rule);setTextColor(paper.ink);setOnClickListener{dismissKeyboard();onClick()}},LayoutParams(0,dp(48),1f))
            }
            action("Open","Open highlighted passage"){open(item.id)}
            action("Note","View or edit note"){edit(item.id)}
            action("Remove","Remove highlight and note"){remove(item.id)}
            column.addView(actions,LayoutParams(-1,-2))
            return column
        }
    }
    init{
        orientation=VERTICAL;isFocusableInTouchMode=true;setPadding(dp(16),dp(8),dp(16),dp(12))
        val top=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
        top.addView(backButton,LayoutParams(0,dp(48),1f));top.addView(exportButton,LayoutParams(-2,dp(48)))
        addView(top,LayoutParams(-1,-2));addView(title,LayoutParams(-1,-2))
        val searchRow=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
        searchRow.addView(query,LayoutParams(0,-2,1f));searchRow.addView(clearQuery,LayoutParams(-2,-2))
        addView(searchRow,LayoutParams(-1,-2));addView(filterPicker,LayoutParams(-1,dp(48)))
        addView(note,LayoutParams(-1,-2));addView(list,LayoutParams(-1,0,1f));list.adapter=adapter
        filterPicker.onItemSelectedListener=object:android.widget.AdapterView.OnItemSelectedListener{
            override fun onNothingSelected(parent:AdapterView<*>?){}
            override fun onItemSelected(parent:AdapterView<*>?,view:View?,position:Int,id:Long){
                filter=position;refresh()
            }
        }
        query.doAfterTextChanged{refresh()}
        appearance(paper)
    }
    private fun normalize(value:String)=Normalizer.normalize(value,Normalizer.Form.NFD)
        .replace(accents,"").lowercase(Locale.ROOT)
    private fun dismissKeyboard(){
        query.windowToken?.let{(context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(it,0)}
        query.clearFocus();requestFocus()
    }
    fun resetFilters(){
        filter=0;filterPicker.setSelection(0);query.setText("");dismissKeyboard();refresh()
    }
    fun show(items:List<Annotations.Mark>){
        val next=items.toList().asReversed()
        if(all!=next){
            all=next;indexed=all.map{Indexed(it,normalize(it.span.exactText+" "+it.note))}
        }
        refresh()
    }
    private fun refresh(){
        val tokens=normalize(query.text.toString().take(120)).trim().split(words).filter{it.isNotEmpty()}
        val next=indexed.filter{entry->
            (filter==0||filter==1&&entry.mark.note.isNotBlank()||filter==2&&entry.mark.note.isBlank())&&
                tokens.all{it in entry.search}
        }.map{it.mark}
        if(marks!=next){marks=next;adapter.notifyDataSetChanged()}
        clearQuery.visibility=if(query.text.isNullOrBlank())GONE else VISIBLE
        exportButton.isEnabled=all.isNotEmpty()
        notice(when{
            all.isEmpty()->"Select a passage while reading to highlight it or add a note."
            tokens.isEmpty()&&filter==0->"${all.size} highlighted passages"
            marks.isEmpty()->"No matching entries · ${all.size} in this book"
            else->"${marks.size} of ${all.size} entries"
        })
    }
    fun notice(text:String){note.text=text}
    fun appearance(value:ReaderStyle.Paper){
        paper=value;setBackgroundColor(value.back);title.setTextColor(value.ink);note.setTextColor(value.muted)
        list.divider=ColorDrawable(value.rule);list.dividerHeight=dp(1);adapter.notifyDataSetChanged()
        query.setTextColor(value.ink);query.setHintTextColor(value.muted)
        (filterPicker.adapter as? BaseAdapter)?.notifyDataSetChanged()
        for(b in listOf(backButton,exportButton,clearQuery)){b.setTextColor(value.ink);b.backgroundTintList=ColorStateList.valueOf(value.rule)}
    }
}
