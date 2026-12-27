package com.quietpixel.readiumlab

import android.content.DialogInterface
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlertDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class SpanishDictionaryRuntimeTest{
    @Test fun actualLicensedSpanishLemmasLinkToVerifiedEnglishGlossAndAccentsStayDistinct()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val spanish=OfflineDictionary.lookup(app,"¿Epistemología?",OfflineDictionary.Language.SPANISH)
        assertEquals("epistemología",spanish.query)
        assertEquals(OfflineDictionary.Language.SPANISH,spanish.language)
        assertTrue(spanish.senses.any{it.headword=="epistemología"&&it.definition.contains("knowledge",ignoreCase=true)})
        assertTrue(spanish.body().contains("English gloss:"));assertTrue(spanish.body().contains("CC BY 3.0"))
        val river=OfflineDictionary.lookup(app,"río",OfflineDictionary.Language.SPANISH)
        assertTrue(river.senses.any{it.definition.contains("water",ignoreCase=true)})
        assertTrue(river.senses.all{it.headword.equals("río",ignoreCase=true)})
        val unaccented=OfflineDictionary.lookup(app,"epistemologia",OfflineDictionary.Language.SPANISH)
        assertTrue(unaccented.senses.isEmpty());assertTrue(unaccented.body().contains("retaining accents"))
        val breath=OfflineDictionary.lookup(app,"respirar",OfflineDictionary.Language.SPANISH)
        assertTrue(breath.senses.any{it.synonyms.contains("aspirar")})
        assertTrue(breath.senses.size<=16)
        val english=OfflineDictionary.lookup(app,"epistemology")
        assertTrue(english.senses.isNotEmpty());assertEquals(OfflineDictionary.Language.ENGLISH,english.language)
        assertFalse(english.body().contains("Spanish MCR"))
        assertTrue(OfflineDictionary.lookup(app,"https://example.invalid",OfflineDictionary.Language.SPANISH).senses.isEmpty())
    }
    @Test fun nativeManualSpanishLookupShowsExplicitEnglishGlossWithoutLeavingReader(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            MainActivity::class.java.getDeclaredMethod("openDictionary").apply{isAccessible=true}.invoke(activity)
            val dialog=ShadowAlertDialog.getLatestAlertDialog()
            fun views(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))}
            views(dialog.window!!.decorView).filterIsInstance<EditText>().single().setText("epistemología")
            assertEquals("Spanish",dialog.getButton(DialogInterface.BUTTON_NEUTRAL).text.toString())
            dialog.getButton(DialogInterface.BUTTON_NEUTRAL).performClick()
            val end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(20)
            var body=""
            while(System.nanoTime()<end){
                shadowOf(Looper.getMainLooper()).idle()
                val next=ShadowAlertDialog.getLatestAlertDialog()
                if(next!==dialog){body=shadowOf(next).message?.toString().orEmpty();if(body.isNotEmpty())break}
                Thread.sleep(25)
            }
            assertTrue(body.contains("English gloss:"));assertTrue(body.contains("knowledge",ignoreCase=true))
            assertEquals("English lookup",ShadowAlertDialog.getLatestAlertDialog().getButton(DialogInterface.BUTTON_NEUTRAL).text.toString())
            assertEquals(0,MainActivity::class.java.getDeclaredField("mode").apply{isAccessible=true}.getInt(activity))
        }finally{controller.pause().stop().destroy()}
    }
}
