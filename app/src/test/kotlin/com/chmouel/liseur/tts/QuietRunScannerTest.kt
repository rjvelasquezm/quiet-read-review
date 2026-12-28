package com.chmouel.liseur.tts

import org.junit.Assert.*
import org.junit.Test

class QuietRunScannerTest {
    private fun pcm(frames: Int, sample: Int): ByteArray = ByteArray(frames * 2).also { a ->
        for (i in 0 until frames) {
            a[i * 2] = sample.toByte()
            a[i * 2 + 1] = (sample shr 8).toByte()
        }
    }

    @Test fun quietRunRemainsOneGlobalIntervalAcrossNonAlignedChunkSeam() {
        val runs=mutableListOf<QuietRunScanner.Run>()
        val scan=QuietRunScanner { runs+=it }
        // loud 100ms, quiet 300ms split at 113.4ms into quiet, loud 100ms.
        scan.append(pcm(2400,3277)+pcm(2721,0),0)
        scan.append(pcm(4479,0)+pcm(2400,3277),5121)
        scan.finish()
        assertEquals(listOf(QuietRunScanner.Run(2400,9600,1,"internal")),runs)
    }

    @Test fun shortPauseAndAboveThresholdAreNotLongQuietRuns() {
        val runs=mutableListOf<QuietRunScanner.Run>();val scan=QuietRunScanner { runs+=it }
        scan.append(pcm(2400,3277)+pcm(2400,0)+pcm(4800,327),0)
        scan.finish()
        assertTrue(runs.isEmpty())
    }

    @Test fun belowThresholdQuietRunUsesActualEncodedPcm() {
        val runs=mutableListOf<QuietRunScanner.Run>();val scan=QuietRunScanner { runs+=it }
        scan.append(pcm(2400,3277)+pcm(4800,160)+pcm(2400,3277),0)
        scan.finish()
        assertEquals(listOf(QuietRunScanner.Run(2400,7200,0,"internal")),runs)
    }

    @Test fun leadingTrailingAndPartialWindowRecordedSeparately() {
        val runs=mutableListOf<QuietRunScanner.Run>();val scan=QuietRunScanner { runs+=it }
        scan.append(pcm(3600,0)+pcm(2400,3277)+pcm(3610,0),0)
        scan.finish()
        assertEquals(listOf(QuietRunScanner.Run(0,3600,0,"leading"),
            QuietRunScanner.Run(6000,9610,0,"trailing")),runs)
    }

    @Test fun rejectsDiscontinuousFramesRatherThanInventingOffset() {
        val scan=QuietRunScanner {}
        scan.append(pcm(240,0),0)
        assertThrows(IllegalArgumentException::class.java) { scan.append(pcm(240,0),239) }
    }
}
