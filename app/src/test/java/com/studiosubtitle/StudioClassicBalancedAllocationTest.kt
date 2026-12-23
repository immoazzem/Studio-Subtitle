package com.studiosubtitle
import org.junit.Assert.*
import org.junit.Test

class StudioClassicBalancedAllocationTest {
    private fun word(id:Int,text:String,start:Int,end:Int)=StudioClassicBalancedWords.Word(listOf(id),text,start,end,.5)
    private fun seg(vararg ids:Int)=StudioClassicSeek.Segment(0,100, listOf(50364)+ids.toList()+listOf(50365),StudioClassicSeek.Timing.MEASURED)
    @Test fun preservesAdjustedSlotsAndAllocatesWholePunctuationAcrossBoundary() {
        val raw=listOf(word(1,"あ",0,100),word(2,"。",100,900),word(3,"次",900,1000))
        val r=StudioClassicBalancedAllocation.allocate(raw,listOf(seg(1),seg(2,3)))
        assertEquals(raw,r.slots.map{it.measured})
        assertEquals(listOf("あ。","","次"),r.slots.map{it.merged.text})
        assertEquals(listOf(1,2),r.slots[0].merged.ids)
        assertEquals(.1,r.slots[0].endSeconds,1e-15)
        assertEquals(.3,r.slots[1].endSeconds,1e-15)
        assertEquals(listOf("あ。"),r.segments[0].visibleWords.map{it.merged.text})
        assertEquals(listOf("次"),r.segments[1].visibleWords.map{it.merged.text})
        assertEquals(listOf(0,1,0,2),r.segments[0].let{listOf(it.requestedStart,it.requestedEnd,it.consumedStart,it.consumedEnd)})
        assertEquals(listOf(1,3,2,3),r.segments[1].let{listOf(it.requestedStart,it.requestedEnd,it.consumedStart,it.consumedEnd)})
        assertTrue(r.segments.all{it.crossedBoundary})
        assertEquals(listOf(1,2,3),r.segments.flatMap{it.slots}.flatMap{it.merged.ids})
    }
    @Test fun exactBoundaryAndTrailingBlankSlotsRemainInResult() {
        val raw=listOf(word(1,"語",0,100),word(2,"。",100,200))
        val r=StudioClassicBalancedAllocation.allocate(raw,listOf(seg(1,2)))
        assertFalse(r.segments.single().crossedBoundary)
        assertEquals(1,r.segments.single().slots.size)
        assertEquals(2,r.slots.size)
        assertEquals("",r.slots.last().merged.text)
        assertEquals(listOf(2),r.slots.last().measured.ids)
    }
    @Test fun sameTokenCountWrongIdentityAndOmittedTailFailClosed() {
        val raw=listOf(word(1,"語",0,100),word(2,"文",100,200))
        assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedAllocation.allocate(raw,listOf(seg(2,1)))}
        assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedAllocation.allocate(raw,listOf(seg(1)))}
        assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedAllocation.allocate(raw,listOf(seg(1,2,3)))}
    }
    @Test fun aGroupCanCoverSeveralSegmentsWithoutSplittingOrInventingText() {
        val raw=listOf(StudioClassicBalancedWords.Word(listOf(1,2,3),"日",0,100,.5))
        val r=StudioClassicBalancedAllocation.allocate(raw,listOf(seg(1),seg(2),seg(3)))
        assertEquals(listOf(1,0,0),r.segments.map{it.visibleWords.size})
        assertTrue(r.segments.all{it.crossedBoundary})
        assertEquals(listOf(1,2,3),r.segments.flatMap{it.visibleWords}.flatMap{it.merged.ids})
    }
    @Test fun emptyAndCancellation() {
        assertTrue(StudioClassicBalancedAllocation.allocate(emptyList(),emptyList()).slots.isEmpty())
        assertTrue(StudioClassicBalancedAllocation.allocate(emptyList(),listOf(seg())).segments.single().visibleWords.isEmpty())
        assertThrows(IllegalStateException::class.java){StudioClassicBalancedAllocation.allocate(emptyList(),emptyList(),checkCancelled={error("stop")})}
    }
}
