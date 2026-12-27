package com.quietpixel.readiumlab

import android.content.Intent
import android.os.Looper
import android.os.SystemClock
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
import java.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[37])
@GraphicsMode(GraphicsMode.Mode.LEGACY)
class NarrationSleepRuntimeTest{
    private val a="a".repeat(64);private val b="b".repeat(64)
    @Test fun monotonicDeadlineCannotStopAnotherBookOrReplacementTimer(){
        val timer=NarrationSleep()
        assertNull(timer.ticket(a))
        val first=timer.arm(a,5,1000)
        assertEquals(301_000L,first.deadline)
        assertFalse(timer.expired(first,a,300_999));assertTrue(timer.expired(first,a,301_000))
        assertFalse(timer.expired(first,b,301_000))
        val replaced=timer.arm(a,10,2000)
        assertFalse(timer.expired(first,a,999_999))
        assertEquals(10L,NarrationSleep.minutesLeft(replaced.deadline,2000))
        timer.cancel()
        assertFalse(timer.expired(replaced,a,999_999));assertNull(timer.ticket(a))
        assertTrue(runCatching{timer.arm(a,1,0)}.isFailure)
    }
    @Test fun actualServiceTimerExpiresToPausedWithoutStartingNewAudio(){
        val controller=Robolectric.buildService(NarrationService::class.java).create()
        try{
            val service=controller.get()
            val control=service.onBind(Intent().setAction(NarrationService.ACTION_BIND)) as NarrationService.Port
            assertFalse(control.setSleepTimer(5))
            val anchor=requireNotNull(Locator.fromJSON(JSONObject().put("href","one.xhtml").put("type","application/xhtml+xml").put("locations",JSONObject().put("progression",0.4))))
            @Suppress("UNCHECKED_CAST")
            val state=NarrationService::class.java.getDeclaredField("mutable").apply{isAccessible=true}.get(service) as MutableStateFlow<NarrationService.ViewState>
            // A synthetic session state only; no media engine/device/loudness proof.
            state.value=NarrationService.ViewState(phase=NarrationService.Phase.PLAYING,bookId=a,anchor=anchor,audible=anchor)
            val now=SystemClock.elapsedRealtime()
            assertTrue(control.setSleepTimer(5))
            assertEquals(now+5*60_000,control.state.value.sleepDeadline)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(4))
            assertEquals(NarrationService.Phase.PLAYING,control.state.value.phase)
            assertTrue(control.setSleepTimer(10))
            val replacement=control.state.value.sleepDeadline
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(1))
            assertEquals(replacement,control.state.value.sleepDeadline)
            assertEquals(NarrationService.Phase.PLAYING,control.state.value.phase)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(9))
            assertEquals(NarrationService.Phase.PAUSED,control.state.value.phase)
            assertEquals(anchor,control.state.value.audible)
            assertEquals("Sleep timer ended. Press Play to resume.",control.state.value.detail)
            assertNull(control.state.value.sleepDeadline)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(30))
            assertEquals(NarrationService.Phase.PAUSED,control.state.value.phase)
        }finally{controller.destroy()}
    }
}
