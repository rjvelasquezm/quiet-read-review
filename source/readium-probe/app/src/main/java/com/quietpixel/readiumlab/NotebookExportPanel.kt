package com.quietpixel.readiumlab

import android.content.Context
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.InputMethodManager
import android.view.inputmethod.EditorInfo
import android.widget.*
import androidx.core.widget.doAfterTextChanged

/** Native selection dialog; hidden editions require two separate intentional choices. */
internal class NotebookExportPanel(context:Context,private val scope:NotebookExport.Selection,
                                   private val paper:ReaderStyle.Paper):LinearLayout(context){
    private fun dp(n:Int)=Math.round(n*resources.displayMetrics.density)
    val query=EditText(context).apply{
        hint="Find a book";contentDescription="Filter export books by title";isSingleLine=true;minHeight=dp(48)
        setTextColor(paper.ink);setHintTextColor(paper.muted);textSize=16f
        filters=arrayOf(android.text.InputFilter.LengthFilter(120));imeOptions=EditorInfo.IME_ACTION_DONE
        setOnEditorActionListener{_,action,_->if(action==EditorInfo.IME_ACTION_DONE){dismissKeyboard();true}else false}
    }
    val includeHidden=CheckBox(context).apply{
        text="Show hidden books for individual selection";setTextColor(paper.ink);minHeight=dp(48)
        visibility=if(scope.hiddenAvailable)VISIBLE else GONE
        setOnCheckedChangeListener{_,checked->scope.showHidden(checked);refresh()}
    }
    private val controls=LinearLayout(context).apply{gravity=Gravity.CENTER_VERTICAL}
    private fun button(text:String,action:()->Unit)=Button(context).apply{
        this.text=text;isAllCaps=false;textSize=14f;minHeight=dp(48);minWidth=dp(48);setTextColor(paper.ink)
        setOnClickListener{dismissKeyboard();action()};controls.addView(this,LayoutParams(0,-2,1f))
    }
    val selectShown=button("Select shown"){
        if(!scope.chooseShown(query.text.toString())){refresh("Select at most ${NotebookExport.MAX_BOOKS} books. Refine the filter.");return@button}
        refresh()
    }.apply{contentDescription="Select shown non-hidden books"}
    val clear=button("Clear selection"){scope.clear();refresh()}
    private val status=TextView(context).apply{textSize=14f;setTextColor(paper.muted);accessibilityLiveRegion=View.ACCESSIBILITY_LIVE_REGION_POLITE}
    val list=ListView(context).apply{divider=android.graphics.drawable.ColorDrawable(paper.rule);dividerHeight=dp(1)}
    private var shown:List<NotebookExport.Edition> = emptyList()
    var onSelectionChanged:(Boolean)->Unit={}
    private val adapter=object:BaseAdapter(){
        override fun getCount()=shown.size
        override fun getItem(position:Int)=shown[position]
        override fun getItemId(position:Int)=position.toLong()
        override fun getView(position:Int,convertView:View?,parent:ViewGroup):View{
            val entry=shown[position]
            return CheckBox(context).apply{
                text=entry.title+" · "+entry.id.take(8)+(if(entry.hidden)" · Hidden" else "")
                setTextColor(paper.ink);textSize=16f;minHeight=dp(56);setPadding(dp(4),dp(4),dp(4),dp(4))
                isChecked=scope.selected(entry.id)
                setOnCheckedChangeListener{button,checked->
                    if(!scope.choose(entry.id,checked)){button.isChecked=false;refresh("Select at most ${NotebookExport.MAX_BOOKS} books.")}
                    else updateStatus()
                }
            }
        }
    }
    init{
        orientation=VERTICAL;isFocusableInTouchMode=true;setPadding(dp(16),dp(4),dp(16),dp(8));setBackgroundColor(paper.back)
        addView(query,LayoutParams(-1,-2));addView(includeHidden,LayoutParams(-1,-2));addView(controls,LayoutParams(-1,-2))
        addView(status,LayoutParams(-1,-2));addView(list,LayoutParams(-1,dp(220)));list.adapter=adapter
        query.doAfterTextChanged{refresh()};refresh();requestFocus()
    }
    private fun dismissKeyboard(){query.windowToken?.let{(context.getSystemService(Context.INPUT_METHOD_SERVICE) as? InputMethodManager)?.hideSoftInputFromWindow(it,0)};query.clearFocus();requestFocus()}
    private fun updateStatus(error:String?=null){status.text=error?:"${scope.count} selected · ${shown.size} shown. Hidden books require individual selection.";onSelectionChanged(scope.count>0)}
    private fun refresh(error:String?=null){shown=scope.shown(query.text.toString());adapter.notifyDataSetChanged();updateStatus(error)}
    fun selection()=scope.snapshot()
}
