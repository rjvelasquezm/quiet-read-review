package com.quietpixel.readiumlab

import android.app.Activity
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import org.robolectric.Robolectric
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowAlertDialog
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class DictionaryRuntimeTest{
    @Test fun realBundledWordNetExactAndInflectedLookupWithoutGeneratingDefinitions()=runBlocking{
        val app=RuntimeEnvironment.getApplication()
        val result=OfflineDictionary.lookup(app,"  Epistemology, ")
        assertEquals("epistemology",result.query)
        assertTrue(result.senses.any{it.definition.contains("knowledge",ignoreCase=true)})
        assertTrue(result.body().contains("Princeton WordNet 3.0"))
        val mice=OfflineDictionary.lookup(app,"mice")
        assertTrue(mice.senses.any{it.headword=="mouse"})
        val running=OfflineDictionary.lookup(app,"running")
        assertTrue(running.senses.any{it.headword=="run"&&it.part=="verb"})
        val phrase=OfflineDictionary.lookup(app,"opportunity cost")
        // The source dictionary, not an AI, decides which senses it has.
        assertTrue(phrase.senses.any{it.headword=="opportunity cost"});assertTrue(phrase.senses.size<=16)
        val absent=OfflineDictionary.lookup(app,"qwertyzxnonexistent")
        assertTrue(absent.senses.isEmpty());assertTrue(absent.body().contains("No English dictionary match"))
        assertTrue(OfflineDictionary.lookup(app,"https://example.com").senses.isEmpty())
    }

    @Test fun manualLookupOpensNativeDefinitionDialogWithoutStartingAudio(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val activity=controller.get()
            val method=MainActivity::class.java.getDeclaredMethod("openDictionary").apply{isAccessible=true}
            method.invoke(activity)
            val query=ShadowAlertDialog.getLatestAlertDialog()
            fun views(v:View):Sequence<View> = sequence{yield(v);if(v is ViewGroup)for(i in 0 until v.childCount)yieldAll(views(v.getChildAt(i)))}
            views(query.window!!.decorView).filterIsInstance<EditText>().single().setText("opportunity cost")
            query.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            val end=System.nanoTime()+java.util.concurrent.TimeUnit.SECONDS.toNanos(15)
            var body=""
            while(System.nanoTime()<end){
                shadowOf(Looper.getMainLooper()).idle()
                val dialog=ShadowAlertDialog.getLatestAlertDialog()
                if(dialog!==query){body=shadowOf(dialog).message?.toString().orEmpty();if(body.isNotEmpty())break}
                Thread.sleep(25)
            }
            assertTrue(body.contains("Princeton WordNet 3.0"))
            assertTrue(body.contains("cost",ignoreCase=true))
            assertEquals(0,MainActivity::class.java.getDeclaredField("mode").apply{isAccessible=true}.getInt(activity))
        }finally{controller.pause().stop().destroy()}
    }
}
