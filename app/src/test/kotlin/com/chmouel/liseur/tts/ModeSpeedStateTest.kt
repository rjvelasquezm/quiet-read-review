package com.chmouel.liseur.tts

import com.chmouel.liseur.readaloud.ListeningPresentation
import com.chmouel.liseur.readaloud.ModeSpeeds
import com.chmouel.liseur.readaloud.NarrationMode
import org.junit.Assert.*
import org.junit.Test

class ModeSpeedStateTest {
    private val read = NarrationMode.READ_ALONG
    private val audio = NarrationMode.AUDIO_ONLY

    @Test fun independentDefaultsAndOverlaidEdits() {
        val saved=ModeSpeeds()
        assertEquals(1.25f,saved[read]);assertEquals(1f,saved[audio])
        val p=mapOf(audio to PendingModeSpeed(1,.9f))
        val next=effectiveSpeeds(saved,p)
        assertEquals(1.25f,next[read]);assertEquals(.9f,next[audio])
    }
    @Test fun oldWriteCannotClearNewerOrOtherMode() {
        val one=PendingModeSpeed(1,1.3f);val two=PendingModeSpeed(2,1.5f)
        val three=PendingModeSpeed(3,.9f)
        val p=mapOf(read to two,audio to three)
        assertEquals(p, acknowledgeSpeed(p,read,one,ModeSpeeds(1.3f,1f)))
        assertEquals(p, acknowledgeSpeed(p,read,two,ModeSpeeds(1.3f,1f)))
        assertEquals(mapOf(audio to three),acknowledgeSpeed(p,read,two,ModeSpeeds(1.5f,1f)))
        assertEquals(mapOf(read to two),acknowledgeSpeed(p,audio,three,ModeSpeeds(1.3f,.9f)))
    }
    @Test fun modeBelongsToListenOnlyNotCollapsedScreen() {
        val p=ListeningPresentation(listenOnly=true,collapsed=true)
        assertFalse(p.fullScreen);assertEquals(audio,p.mode)
        assertEquals(audio,p.copy(collapsed=false).mode)
        assertEquals(read,p.copy(listenOnly=false).mode)
    }
    @Test fun rejectedRateIsNotRetriedAndEffectiveRateStaysReal() {
        val state=TrackRateState();var calls=0
        repeat(8) {
            val rejected=state.request(1.25f){ calls++;throw IllegalArgumentException("unsupported") }
            assertEquals(AppliedRate(1.25f,1f,true),rejected)
        }
        assertEquals(1,calls)
        assertEquals(AppliedRate(),state.request(1f){ error("already applied") })
        assertEquals(AppliedRate(1.25f,1.25f),state.request(1.25f){ calls++ })
        assertEquals(2,calls)
    }
    @Test fun ratesChangeBothWaysWithoutResettingTheState() {
        val state=TrackRateState();val rates=mutableListOf<Float>()
        listOf(1.25f,1f,1.25f,1.25f).forEach { requested ->
            assertEquals(requested,state.request(requested){ rates+=it }.effective)
        }
        assertEquals(listOf(1.25f,1f,1.25f),rates)
    }
}
