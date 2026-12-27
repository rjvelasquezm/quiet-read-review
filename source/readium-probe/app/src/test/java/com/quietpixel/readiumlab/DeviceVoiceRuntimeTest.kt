package com.quietpixel.readiumlab

import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.nio.ByteBuffer
import java.nio.ByteOrder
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
class DeviceVoiceRuntimeTest {
    private fun voice(name:String,locale:Locale=Locale.US,network:Boolean=false,features:Set<String> = emptySet(),quality:Int=Voice.QUALITY_NORMAL)=
        Voice(name,locale,quality,Voice.LATENCY_NORMAL,network,features)
    @Test fun deviceSelectionRejectsNetworkRequiredNetworkFeatureMissingAndWrongLanguage(){
        val local=voice("local")
        val network=voice("network",network=true,quality=Voice.QUALITY_VERY_HIGH)
        val onlineFeature=voice("cloud",features=setOf(TextToSpeech.Engine.KEY_FEATURE_NETWORK_SYNTHESIS))
        val notInstalled=voice("notinstalled",features=setOf(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED))
        val wrong=voice("spanish",Locale.forLanguageTag("es-VE"))
        assertEquals(local,DeviceOfflineVoice.choose(setOf(network,onlineFeature,notInstalled,wrong,local),"en"))
        assertNull(DeviceOfflineVoice.choose(setOf(network,onlineFeature,notInstalled,wrong),"en"))
        assertEquals(wrong,DeviceOfflineVoice.choose(setOf(local,wrong),"es"))
        val fallback=DeviceOfflineVoice(RuntimeEnvironment.getApplication())
        try{assertNull(fallback.synthesize("Do not synthesize canceled text.","en",1f,AtomicBoolean(true)))}finally{fallback.close()}
    }
    private fun wav(samples:ShortArray,channels:Int=1,rate:Int=24000):ByteArray{
        val count=samples.size*2
        return ByteBuffer.allocate(44+count).order(ByteOrder.LITTLE_ENDIAN)
            .put("RIFF".toByteArray()).putInt(36+count).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(channels.toShort()).putInt(rate).putInt(rate*channels*2)
            .putShort((channels*2).toShort()).putShort(16).put("data".toByteArray()).putInt(count)
            .apply{samples.forEach{putShort(it)}}.array()
    }
    @Test fun validatedDevicePcmPreservesActualRateAndSamplesAndRejectsMalformedOrSilent(){
        val raw=shortArrayOf(100,-500,3000,12)
        val clip=DeviceWave.decode(wav(raw,rate=22050))
        assertEquals(22050,clip.sampleRate);assertArrayEquals(raw,clip.samples)
        val stereo=DeviceWave.decode(wav(shortArrayOf(300,100,-600,-200),channels=2))
        assertArrayEquals(shortArrayOf(200,-400),stereo.samples)
        for(invalid in listOf(wav(shortArrayOf(0,0)),wav(raw).copyOf(45),wav(raw,rate=1200),wav(raw).apply{this[0]=0})){
            assertTrue(runCatching{DeviceWave.decode(invalid)}.isFailure)
        }
    }
    @Test fun actualBackendChoiceRequiresExplicitConsentAndDoesNotStartAudio(){
        val controller=Robolectric.buildActivity(MainActivity::class.java).create().start().resume().visible()
        try{
            val a=controller.get()
            val method=MainActivity::class.java.getDeclaredMethod("openNarrationSettings").apply{isAccessible=true}
            method.invoke(a)
            var dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            dialog.listView.performItemClick(dialog.listView,3,3)
            dialog=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            dialog.listView.performItemClick(dialog.listView,1,1)
            val consent=org.robolectric.shadows.ShadowAlertDialog.getLatestAlertDialog()
            assertEquals(LocalBackend.BUNDLED,NarrationSettings.load(a).backend)
            assertNotNull(consent.getButton(android.app.AlertDialog.BUTTON_POSITIVE))
            consent.getButton(android.app.AlertDialog.BUTTON_POSITIVE).performClick()
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals(LocalBackend.DEVICE_OFFLINE,NarrationSettings.load(a).backend)
            assertEquals(LocalBackend.DEVICE_OFFLINE,NarrationSettings.load(a).preferences().backend)
            val mode=MainActivity::class.java.getDeclaredField("mode").apply{isAccessible=true}
            assertEquals(0,mode.getInt(a))
        }finally{controller.pause().stop().destroy()}
    }
}
