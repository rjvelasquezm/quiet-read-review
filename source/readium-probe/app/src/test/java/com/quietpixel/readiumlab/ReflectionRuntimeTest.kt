package com.quietpixel.readiumlab

import android.content.DialogInterface
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import androidx.fragment.app.FragmentActivity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog

/** Inject a synthetic, already validated question to test only UI. No SDK, account or inference. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class ReflectionRuntimeTest{
    private fun findEdit(v:View):EditText?{
        if(v is EditText)return v
        if(v is ViewGroup)for(i in 0 until v.childCount)findEdit(v.getChildAt(i))?.let{return it}
        return null
    }
    @Test fun optionalReactionDoesNotRequestUntilUserChooses(){
        val controller=Robolectric.buildActivity(FragmentActivity::class.java).setup()
        val activity=controller.get()
        val link=NanoReadingLink(activity){ReaderStyle.Paper.NIGHT}
        try{
            val excerpt="The gate was open, but she knocked."
            val question=NanoDialoguePolicy.Question("The gate was open","Why might she choose to knock?")
            // Test private UI helper only; validates prompt UX without initiating a model.
            val method=NanoReadingLink::class.java.getDeclaredMethod("showReflection",String::class.java,
                NanoDialoguePolicy.Question::class.java,kotlin.jvm.functions.Function0::class.java)
            method.isAccessible=true
            method.invoke(link,excerpt,question,{true})
            val dialog=ShadowAlertDialog.getLatestAlertDialog()
            assertNotNull(dialog)
            val edit=findEdit(dialog.window!!.decorView)
            assertNotNull(edit)
            assertFalse(edit!!.isSaveEnabled)
            assertEquals(View.IMPORTANT_FOR_AUTOFILL_NO,edit.importantForAutofill)
            assertTrue(edit.imeOptions and EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING != 0)
            val send=dialog.getButton(DialogInterface.BUTTON_POSITIVE)
            assertFalse(send.isEnabled)
            edit.setText("She may be respecting a boundary.")
            assertTrue(send.isEnabled)
            dialog.getButton(DialogInterface.BUTTON_NEGATIVE).performClick()
            assertFalse(link.canExplain()) // no consent, SDK, or generation happened
        }finally{link.close();controller.pause().stop().destroy()}
    }
}
