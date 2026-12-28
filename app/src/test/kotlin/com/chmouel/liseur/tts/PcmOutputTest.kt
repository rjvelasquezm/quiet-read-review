package com.chmouel.liseur.tts

import android.app.Application
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@Config(sdk = [35], application = Application::class)
@RunWith(RobolectricTestRunner::class)
class PcmOutputTest {
    @Test
    fun completedAudioKeepsItsHeardPositionUntilHalted() = runTest {
        var speed = 1.3f
        val output = AudioTrackPcmOutput(speed = { speed }, writer = StandardTestDispatcher(testScheduler))
        val frames = 3 * SpeechAudio.SAMPLE_RATE
        val pcm = ByteArray(frames * 2)
        try {
            output.play(pcm)
            assertEquals(frames, output.halt())
            assertNull(output.halt())

            speed = 2.4f
            output.play(pcm, fromFrame = SpeechAudio.SAMPLE_RATE)
            assertEquals(frames, output.halt())
        } finally {
            output.release()
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun activeTrackChangesRateWhileNextChunkIsStillBlocked() = runTest {
        val rates=MutableStateFlow(1f)
        val track=createSpeechTrack()
        var instances=0
        val output=AudioTrackPcmOutput({rates.value},StandardTestDispatcher(testScheduler),
            newTrack={instances++;track},rateChanges=rates)
        val blocked=CompletableDeferred<Unit>();val atWait=CompletableDeferred<Unit>()
        try {
            val playing=launch {
                output.playStream(flow {
                    emit(ByteArray(48000))
                    atWait.complete(Unit)
                    blocked.await()
                    emit(ByteArray(48000))
                })
            }
            runCurrent()
            assertTrue("audio producer must be blocked",atWait.isCompleted)
            val clip=checkNotNull(output.clipIdentity())
            rates.value=1.25f
            runCurrent()
            assertEquals(AppliedRate(1.25f,1.25f),output.effectiveRate.value)
            assertEquals(1.25f,track.playbackParams.speed)
            assertEquals(1f,track.playbackParams.pitch)
            assertSame(clip,output.clipIdentity())
            assertEquals(1,instances)
            rates.value=1f;runCurrent()
            assertEquals(AppliedRate(),output.effectiveRate.value)
            assertSame(clip,output.clipIdentity())
            blocked.complete(Unit);playing.join()
            assertEquals(48000,output.halt())
        } finally { output.release() }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun stoppedClipCannotApplyLaterProfileEmission()=runTest {
        val rates=MutableStateFlow(1f)
        val output=AudioTrackPcmOutput({rates.value},StandardTestDispatcher(testScheduler),rateChanges=rates)
        val blocked=CompletableDeferred<Unit>()
        try {
            val playing=launch {
                output.playStream(flow { emit(ByteArray(48000));blocked.await() })
            }
            runCurrent();assertTrue(output.clipIdentity()!=null)
            output.halt()
            rates.value=1.25f;runCurrent()
            assertEquals(AppliedRate(),output.effectiveRate.value)
            assertNull(output.clipIdentity())
            playing.cancelAndJoin()
            output.play(ByteArray(48000))
            assertEquals(AppliedRate(1.25f,1.25f),output.effectiveRate.value)
        } finally { output.release() }
    }

    @Test
    fun `the pcm buffer is sized for the fastest speed`() {
        val minimumBytes = 1928
        val bytes = speechBufferBytes(minimumBytes)
        assertEquals(0, bytes % 2)
        assertTrue(bytes / 2 >= minimumBytes / 2 * ReadAloudSpeed.MAX)
    }
}
