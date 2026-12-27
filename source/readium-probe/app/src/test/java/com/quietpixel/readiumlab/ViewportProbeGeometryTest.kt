package com.quietpixel.readiumlab

import org.junit.Assert.*
import org.junit.Test

class ViewportProbeGeometryTest {
    private val boundary=PageSpeechBoundary(1,"Every street in the",""," old town", "body > p:nth-of-type(4)")
    private fun snapshot(x:Double=411.0,stride:Double=411.0476,w:Double=411.0,scrollWidth:Double=2055.0,
                         points:List<PageSpeechBoundary> = listOf(boundary),shifts:List<Double> = listOf(0.0,411.0)) =
        PageSpeechProbe.Snapshot(points,x,stride,w,760.0,scrollWidth,1,shifts)

    @Test fun fractionalNativePixelStrideAcceptsSubpixelQuantizedSnap() {
        assertTrue(snapshot().snapped())
        assertTrue(snapshot(822.0).snapped())
        assertTrue(snapshot(1644.0).snapped())
    }
    @Test fun transitionOffsetIsNotSettledEvenWhenTextMatchesTwice() {
        val intermediate=snapshot(380.0)
        assertTrue(intermediate.settledWith(intermediate.copy()))
        assertFalse(intermediate.snapped())
        assertFalse(snapshot(420.0).snapped())
    }
    @Test fun changedGeometryOrTextInvalidatesStableSnapshot() {
        val first=snapshot()
        assertFalse(first.settledWith(snapshot(420.0)))
        assertFalse(first.settledWith(snapshot(scrollWidth=2400.0)))
        assertFalse(first.settledWith(snapshot(points=listOf(boundary.copy(quote="other word")))))
        assertFalse(first.settledWith(snapshot(shifts=listOf(0.0,410.0))))
        assertTrue(first.settledWith(first.copy()))
    }
    @Test fun stableImageOnlyPageIsDistinctFromUnmeasurableOrClippedText() {
        val empty=snapshot(points=emptyList()).copy(readableIntersection=false)
        val clipped=empty.copy(readableIntersection=true)
        assertEquals(PageSpeechProbe.CurrentResult.Empty,PageSpeechProbe.classify(empty,empty.copy()))
        assertEquals(PageSpeechProbe.CurrentResult.Unavailable,PageSpeechProbe.classify(empty,clipped))
        assertEquals(PageSpeechProbe.CurrentResult.Unavailable,PageSpeechProbe.classify(clipped,clipped.copy()))
        assertEquals(PageSpeechProbe.CurrentResult.Unavailable,PageSpeechProbe.classify(empty,empty.copy(offset=380.0)))
        val found=snapshot()
        assertEquals(PageSpeechProbe.CurrentResult.Found(listOf(boundary)),PageSpeechProbe.classify(found,found.copy()))
    }
    @Test fun truncatedLastPageUsesActualMaximumOffset() {
        assertTrue(snapshot(x=1589.0,scrollWidth=2000.0).snapped())
    }
}
