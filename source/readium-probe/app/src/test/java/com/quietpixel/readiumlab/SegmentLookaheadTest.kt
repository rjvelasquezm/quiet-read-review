package com.quietpixel.readiumlab

import org.junit.Assert.*
import org.junit.Test

class SegmentLookaheadTest{
    private fun ready(text:String)=SegmentLookahead.Outcome.Ready(text)
    @Test fun earlyPrefetchCannotAdvanceOrReserveFurtherBeforeCurrentHeadCompletes(){
        val state=SegmentLookahead<String>(3)
        assertEquals(0,state.reserve());assertNull(state.reserve())
        assertFalse(state.deliver(1,ready("wrong")))
        assertTrue(state.deliver(0,ready("first")))
        assertNull(state.reserve())
        val first=state.takeCurrent()!!
        assertEquals(0,first.index);assertEquals("first",(first.outcome as SegmentLookahead.Outcome.Ready).clip)
        assertEquals(0,state.completed)
        assertEquals(1,state.reserve())
        assertTrue(state.deliver(1,ready("second")))
        assertFalse(state.deliver(1,ready("duplicate")))
        assertNull(state.takeCurrent());assertNull(state.reserve())
        assertFalse(state.playbackCompleted(1))
        assertTrue(state.playbackCompleted(0));assertEquals(1,state.completed)
        assertEquals(1,state.takeCurrent()!!.index);assertEquals(2,state.reserve())
        assertTrue(state.deliver(2,ready("third")))
        assertTrue(state.playbackCompleted(1));assertEquals(2,state.takeCurrent()!!.index)
        assertNull(state.reserve())
        assertTrue(state.playbackCompleted(2));assertTrue(state.complete);assertEquals(3,state.completed)
        assertFalse(state.playbackCompleted(2));assertNull(state.takeCurrent());assertNull(state.reserve())
    }
    @Test fun twoFutureSlotsStayBoundedAndRespectFailureOrder(){
        val q=SegmentLookahead<String>(5,2)
        assertEquals(0,q.reserve());q.deliver(0,ready("0"));q.takeCurrent()
        assertEquals(1,q.reserve());q.deliver(1,ready("1"))
        assertEquals(2,q.reserve());q.deliver(2,SegmentLookahead.Outcome.Failed("2"))
        assertNull(q.reserve());assertNull(q.takeCurrent());assertFalse(q.playbackCompleted(2))
        assertTrue(q.playbackCompleted(0));assertEquals(1,q.takeCurrent()!!.index)
        assertNull(q.reserve());assertTrue(q.playbackCompleted(1))
        assertEquals(2,q.takeCurrent()!!.index);assertNull(q.reserve());assertFalse(q.complete)
    }
    @Test fun latePrefetchStaysSingleReservationWhenPlaybackFinishesFirst(){
        val state=SegmentLookahead<String>(2)
        assertEquals(0,state.reserve());assertTrue(state.deliver(0,ready("first")))
        state.takeCurrent();assertEquals(1,state.reserve())
        assertTrue(state.playbackCompleted(0))
        assertNull(state.takeCurrent());assertNull(state.reserve())
        assertTrue(state.deliver(1,ready("late")))
        assertEquals(1,state.takeCurrent()!!.index)
        assertTrue(state.playbackCompleted(1));assertTrue(state.complete)
    }
    @Test fun futureFailureIsOnlyConsumedAtItsOwnIndexAndIsTerminal(){
        val state=SegmentLookahead<String>(3)
        state.reserve();state.deliver(0,ready("first"));state.takeCurrent()
        assertEquals(1,state.reserve())
        assertTrue(state.deliver(1,SegmentLookahead.Outcome.Failed("future error")))
        assertNull(state.takeCurrent());assertEquals(0,state.completed);assertTrue(state.isPlaying(0))
        assertTrue(state.playbackCompleted(0))
        val next=state.takeCurrent()!!
        assertEquals(1,next.index);assertEquals("future error",(next.outcome as SegmentLookahead.Outcome.Failed).reason)
        assertNull(state.reserve());assertNull(state.takeCurrent());assertFalse(state.playbackCompleted(1))
        assertFalse(state.complete);assertEquals(1,state.completed)
    }
    @Test fun cancellationReleasesReadyAndRejectsStaleResultsOrHead(){
        val old=SegmentLookahead<String>(2)
        old.reserve();old.deliver(0,ready("A"));old.takeCurrent();old.reserve();old.deliver(1,ready("B"))
        old.cancel()
        assertNull(old.reserve());assertNull(old.takeCurrent());assertFalse(old.playbackCompleted(0))
        assertFalse(old.deliver(1,ready("old")));assertFalse(old.complete)
        val fresh=SegmentLookahead<String>(1)
        fresh.reserve();fresh.deliver(0,ready("new"));assertEquals("new",(fresh.takeCurrent()!!.outcome as SegmentLookahead.Outcome.Ready).clip)
        assertTrue(fresh.playbackCompleted(0));assertTrue(fresh.complete)
    }
    @Test fun cancellationWhileReservedRejectsLateResult(){
        val state=SegmentLookahead<String>(2)
        assertEquals(0,state.reserve());state.cancel()
        assertFalse(state.deliver(0,ready("late")));assertNull(state.takeCurrent());assertNull(state.reserve())
    }
}
