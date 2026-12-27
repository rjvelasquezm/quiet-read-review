package com.quietpixel.readiumlab

import android.R
import android.view.ContextThemeWrapper
import androidx.fragment.app.FragmentActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class QuietDialogRuntimeTest {
    @Test fun explicitPaperControlsDialogPalette(){
        val controller=Robolectric.buildActivity(FragmentActivity::class.java).setup()
        try{
            val activity=controller.get()
            for(paper in ReaderStyle.Paper.values()){
                val themed=ContextThemeWrapper(activity,QuietDialogs.theme(paper))
                val attributes=themed.obtainStyledAttributes(intArrayOf(R.attr.colorBackgroundFloating,R.attr.textColorPrimary,R.attr.textColorSecondary,R.attr.colorAccent))
                val bg=attributes.getColor(0,0)
                val ink=attributes.getColor(1,0)
                val muted=attributes.getColor(2,0)
                val accent=attributes.getColor(3,0)
                attributes.recycle()
                assertEquals(if(paper==ReaderStyle.Paper.NIGHT)0xff121212.toInt() else paper.back,bg)
                assertTrue(ReaderStyle.contrast(ink,bg)>=7.0)
                assertTrue(ReaderStyle.contrast(muted,bg)>=4.5)
                assertTrue(ReaderStyle.contrast(accent,bg)>=4.5)
                val dialog=QuietDialogs.builder(activity,paper).setTitle("Reading note")
                    .setMessage("Sample text").setPositiveButton("Back",null).create()
                dialog.show()
                val message=dialog.findViewById<android.widget.TextView>(android.R.id.message)
                assertNotNull(message)
                assertTrue(ReaderStyle.contrast(message!!.currentTextColor,bg)>=4.5)
                dialog.dismiss()
            }
        }finally{controller.pause().stop().destroy()}
    }
}
