package com.quietpixel.readiumlab

import android.content.Context
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout

/** An ephemeral, compact result-navigation row, not another permanent reader toolbar. */
internal class SearchResultRail(context:Context,previous:()->Unit,results:()->Unit,next:()->Unit,close:()->Unit):LinearLayout(context){
    private fun dp(n:Int)=Math.round(n*resources.displayMetrics.density)
    private fun action(label:String,description:String,cb:()->Unit,size:Int=-2)=Button(context).apply{
        text=label;contentDescription=description;isAllCaps=false;textSize=14f
        minHeight=dp(48);minimumHeight=dp(48);minWidth=dp(48);minimumWidth=dp(48)
        setPadding(dp(5),0,dp(5),0);setSingleLine(true)
        ellipsize=android.text.TextUtils.TruncateAt.END
        setOnClickListener{cb()}
        addView(this,if(size==0)LayoutParams(0,dp(48),1f)else LayoutParams(size,dp(48)))
    }
    val previousButton=action("‹","Previous search result",previous,dp(48))
    val resultsButton=action("Results","Show search results",results,0)
    val nextButton=action("›","Next search result",next,dp(48))
    val doneButton=action("Done","Close search results",close)
    init{orientation=HORIZONTAL;gravity=Gravity.CENTER_VERTICAL;visibility=GONE}
    fun render(state:SearchTraversal.State?,reading:Boolean,busy:Boolean){
        val index=state?.selected
        visibility=if(reading&&index!=null)VISIBLE else GONE
        if(index==null||state==null)return
        val count=state.hits.size.toString()+if(state.truncated)"+" else ""
        resultsButton.text="Result ${index+1} / $count"
        resultsButton.contentDescription="Result ${index+1} of $count. Show search results"
        previousButton.isEnabled=!busy&&state.adjacent(-1)!=null
        nextButton.isEnabled=!busy&&state.adjacent(1)!=null
        resultsButton.isEnabled=!busy;doneButton.isEnabled=!busy
    }
    fun appearance(paper:ReaderStyle.Paper){
        setBackgroundColor(paper.back)
        for(button in listOf(previousButton,resultsButton,nextButton,doneButton)){
            button.setTextColor(paper.ink);button.backgroundTintList=android.content.res.ColorStateList.valueOf(paper.rule)
        }
    }
}
