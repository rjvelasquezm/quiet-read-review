package com.quietpixel.readiumlab

import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.readium.r2.shared.publication.Locator
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class NarrationInterruptionRuntimeTest {
    private val id="a".repeat(64)
    private val anchor=requireNotNull(Locator.fromJSON(JSONObject().put("href","one.xhtml").put("type","application/xhtml+xml").put("locations",JSONObject().put("progression",0.4))))
    private fun field(name:String)=NarrationService::class.java.getDeclaredField(name).apply{isAccessible=true}
    private fun acquire(service:NarrationService):Boolean= NarrationService::class.java.getDeclaredMethod("acquireFocus").apply{isAccessible=true}.invoke(service) as Boolean
    @Suppress("UNCHECKED_CAST")
    private fun state(service:NarrationService)=field("mutable").get(service) as MutableStateFlow<NarrationService.ViewState>
    private fun active(service:NarrationService){
        state(service).value=NarrationService.ViewState(NarrationService.Phase.PLAYING,id,anchor,anchor)
        shadowOf(service.getSystemService(AudioManager::class.java)).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_GRANTED)
        assertTrue(acquire(service))
        assertTrue(field("noisyRegistered").getBoolean(service))
        assertTrue((field("focusLease").get(service) as AudioFocusLease).allowed())
    }
    @Test fun refusedFocusCreatesNoActiveReceiverAndNoPcmPermission(){
        val controller=Robolectric.buildService(NarrationService::class.java).create()
        try{
            val service=controller.get()
            shadowOf(service.getSystemService(AudioManager::class.java)).setNextFocusRequestResponse(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
            assertFalse(acquire(service))
            assertFalse(field("noisyRegistered").getBoolean(service))
            assertFalse((field("focusLease").get(service) as AudioFocusLease).allowed())
            assertNull(field("focusRequest").get(service))
        }finally{controller.destroy()}
    }
    @Test fun actualRegisteredRouteBroadcastRevokesFocusAndPausesAtAudibleAnchor(){
        val controller=Robolectric.buildService(NarrationService::class.java).create()
        try{
            val service=controller.get()
            active(service)
            service.sendBroadcast(Intent("com.quietpixel.unrelated"))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(NarrationService.Phase.PLAYING,state(service).value.phase)
            service.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(NarrationService.Phase.PAUSED,state(service).value.phase)
            assertEquals(anchor,state(service).value.audible)
            assertFalse(field("noisyRegistered").getBoolean(service))
            assertFalse((field("focusLease").get(service) as AudioFocusLease).allowed())
            assertNull(field("focusRequest").get(service))
            assertTrue(state(service).value.detail.startsWith("Audio output changed"))
            // A second output-change event must not alter the stopped session.
            service.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
            shadowOf(Looper.getMainLooper()).idle()
            assertEquals(anchor,state(service).value.anchor)
            assertEquals(NarrationService.Phase.PAUSED,state(service).value.phase)
        }finally{controller.destroy()}
    }
    @Test fun focusLossDisposesOldLeaseAndGainOrStaleLossCannotRestartOrStopNewSession(){
        val controller=Robolectric.buildService(NarrationService::class.java).create()
        try{
            val service=controller.get()
            active(service)
            val old=shadowOf(service.getSystemService(AudioManager::class.java)).lastAudioFocusRequest.listener
            old.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK)
            assertEquals(NarrationService.Phase.PAUSED,state(service).value.phase)
            assertEquals(anchor,state(service).value.audible)
            assertNull(field("focusRequest").get(service))
            old.onAudioFocusChange(AudioManager.AUDIOFOCUS_GAIN)
            assertEquals(NarrationService.Phase.PAUSED,state(service).value.phase)
            active(service)
            val fresh=field("focusRequest").get(service)
            old.onAudioFocusChange(AudioManager.AUDIOFOCUS_LOSS)
            assertEquals(NarrationService.Phase.PLAYING,state(service).value.phase)
            assertSame(fresh,field("focusRequest").get(service))
            val port=service.onBind(Intent().setAction(NarrationService.ACTION_BIND)) as NarrationService.Port
            port.stop()
            assertFalse(field("noisyRegistered").getBoolean(service))
        }finally{controller.destroy()}
    }
}
