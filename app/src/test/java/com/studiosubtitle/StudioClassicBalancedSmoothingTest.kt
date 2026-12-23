package com.studiosubtitle
import org.junit.Assert.*
import org.junit.Test

class StudioClassicBalancedSmoothingTest {
    private fun allocation(start:Long,end:Long,vararg times:Pair<Double,Double>):StudioClassicBalancedAllocation.Result {
        val slots=times.mapIndexed { i,t ->
            val w=StudioClassicBalancedWords.Word(listOf(i+1),"語$i",(t.first*1000).toInt(),(t.second*1000).toInt(),.5)
            StudioClassicBalancedAllocation.Slot(w,w,t.first,t.second)
        }
        val ids=slots.flatMap { it.merged.ids }
        val segment=StudioClassicSeek.Segment(start,end,listOf(50364)+ids+listOf(50365),StudioClassicSeek.Timing.MEASURED)
        return StudioClassicBalancedAllocation.Result(slots,listOf(StudioClassicBalancedAllocation.Segment(segment,slots,0,ids.size,0,ids.size)),.2,.4)
    }
    @Test fun absoluteSeekAndOrdinaryBounds() {
        val a=allocation(1000,1100,.1 to .3,.3 to .5)
        val r=StudioClassicBalancedSmoothing.smooth(a,1000,10.0)
        val s=r.segments.single()
        assertEquals(10.1,s.startSeconds,0.0);assertEquals(10.5,s.endSeconds,0.0)
        assertEquals(10.5,r.lastSpeechTimestamp,0.0);assertEquals(a.slots,s.words.map{it.slot});assertSame(a,r.allocation)
    }
    @Test fun longPauseTwoWordBoundaryUsesAbsoluteSeconds() {
        val a=allocation(1000,1260,0.0 to 1.4,1.4 to 2.6)
        val r=StudioClassicBalancedSmoothing.smooth(a,1000,9.0)
        val s=r.segments.single()
        assertEquals(11.8,s.words[0].startSeconds,1e-14);assertEquals(12.2,s.words[0].endSeconds,1e-14)
        assertEquals(s.words[0].endSeconds,s.words[1].startSeconds,0.0)
        assertEquals(12.6,r.lastSpeechTimestamp,0.0)
        assertEquals(a.slots,s.words.map{it.slot})
    }
    @Test fun preferMeasuredSegmentBoundsWhenWordsTooLong() {
        val a=allocation(90,130,0.0 to 2.0)
        val r=StudioClassicBalancedSmoothing.smooth(a,0,2.0)
        assertEquals(.9,r.segments.single().words.single().startSeconds,0.0)
        assertEquals(1.3,r.segments.single().words.single().endSeconds,0.0)
        assertEquals(.9,r.segments.single().startSeconds,0.0)
        assertEquals(1.3,r.lastSpeechTimestamp,0.0)
    }
    @Test fun emptySegmentDoesNotAdvanceLastSpeech() {
        val r=StudioClassicBalancedSmoothing.smooth(allocation(100,200),0,.8)
        assertTrue(r.segments.single().words.isEmpty());assertEquals(1.0,r.segments.single().startSeconds,0.0)
        assertEquals(2.0,r.segments.single().endSeconds,0.0);assertEquals(.8,r.lastSpeechTimestamp,0.0)
    }
    @Test fun exactBinary64PythonRoundAndCancellation() {
        assertEquals(2.67,StudioClassicBalancedSmoothing.roundCentisecond(2.675),0.0)
        assertEquals(1.0,StudioClassicBalancedSmoothing.roundCentisecond(1.005),0.0)
        assertEquals(1.12,StudioClassicBalancedSmoothing.roundCentisecond(1.125),0.0)
        assertEquals(1.38,StudioClassicBalancedSmoothing.roundCentisecond(1.375),0.0)
        assertEquals(java.lang.Double.doubleToRawLongBits(-0.0),java.lang.Double.doubleToRawLongBits(StudioClassicBalancedSmoothing.roundCentisecond(-0.0001)))
        assertThrows(IllegalStateException::class.java){StudioClassicBalancedSmoothing.smooth(allocation(100,200),0,.8,checkCancelled={error("stop")})}
    }
}
