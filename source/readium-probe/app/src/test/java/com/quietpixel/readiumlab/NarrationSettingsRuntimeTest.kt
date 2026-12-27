package com.quietpixel.readiumlab

import android.app.Activity
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.readium.r2.shared.ExperimentalReadiumApi

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
@OptIn(ExperimentalReadiumApi::class)
class NarrationSettingsRuntimeTest{
    @Test fun exactVoiceAndRatePersistAndReachEngineWithoutSynthesizing(){
        val context=RuntimeEnvironment.getApplication()
        val choice=NarrationSettings(130,9,NarrationSettings.LanguageChoice.SPANISH)
        choice.save(context)
        assertEquals(choice,NarrationSettings.load(context))
        val prefs=NarrationSettings.load(context).preferences()
        val engine=LocalNeuralEngine(context,prefs,{false})
        try{
            assertEquals(1.3f,engine.settings.value.speed,0.001f)
            assertEquals(9,engine.settings.value.speaker)
            assertEquals("es",engine.settings.value.language!!.locale.language)
            assertTrue(engine.settings.value.overrideContentLanguage)
            val auto=NarrationSettings(80,2,NarrationSettings.LanguageChoice.AUTO).preferences()
            val combined=prefs+auto
            assertNull(combined.language)
            engine.submitPreferences(combined)
            assertEquals(0.8f,engine.settings.value.speed,0.001f)
            assertEquals(2,engine.settings.value.speaker)
            assertFalse(engine.settings.value.overrideContentLanguage)
        }finally{engine.close()}
    }
    @Test fun nativeVoiceSettingsDialogPersistsValueWithoutStartingNarration(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=controller.get();val method=MainActivity::class.java.getDeclaredMethod("openNarrationSettings").apply{isAccessible=true}
            fun choose(index:Int,n:Int){
                method.invoke(a)
                val root=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                root.listView.performItemClick(root.listView,index,index.toLong())
                val sub=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
                sub.listView.performItemClick(sub.listView,n,n.toLong())
                org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            }
            choose(0,6);assertEquals(130,NarrationSettings.load(a).speedHundredths)
            choose(1,5);assertEquals(5,NarrationSettings.load(a).speaker)
            choose(2,2);assertEquals(NarrationSettings.LanguageChoice.SPANISH,NarrationSettings.load(a).language)
            val service=MainActivity::class.java.getDeclaredField("mode").apply{isAccessible=true}
            assertEquals(0,service.getInt(a))
        }finally{controller.pause().stop().destroy()}
    }
}
