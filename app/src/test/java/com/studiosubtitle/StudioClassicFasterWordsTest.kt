package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioClassicFasterWordsTest {
    private fun path(n:Int, columns:Int) = buildList {
        // Example complete monotone DTW path, one text jump per two frames.
        var r=0
        for(c in 0 until columns){
            add(r to c)
            if(c%2==1&&r<n){r++;add(r to c)}
        }
        require(r==n)
    }
    private fun token(i:Int)=mapOf(10 to "彼",11 to "。",12 to "A")[i]!!.toByteArray()
    @Test fun consumesWordSlotsAcrossBatchedSubsegments() {
        val input=StudioClassicFasterWordTiming.Input(2912,100,
            listOf(StudioClassicFasterWordTiming.RawSegment(listOf(50364,10,50374),29.1200625,29.3200625),
                StudioClassicFasterWordTiming.RawSegment(listOf(50374,11,12,50384),29.3200625,29.5200625)),
            listOf(10,11,12),listOf(.8f,.7f,.9f),path(3,50))
        val out=StudioClassicFasterWordTiming.timed(input,0.0,::token)
        assertEquals(2,out.segments.size)
        assertEquals(listOf("彼。","A"),out.segments.flatMap{it.words}.map{it.text})
        assertEquals(input.text,out.segments.flatMap{it.words}.flatMap{it.ids})
        assertEquals(out.segments.flatMap{it.words}.last().end,out.lastSpeechTimestamp,0.0)
        assertTrue(out.segments.all{ it.start.isFinite()&&it.end.isFinite() })
    }
    @Test fun emptyTextKeepsRawFractionAndNoSyntheticWords() {
        val raw=StudioClassicFasterWordTiming.RawSegment(emptyList(),.0100625,.072625)
        val out=StudioClassicFasterWordTiming.timed(StudioClassicFasterWordTiming.Input(1,100,listOf(raw),emptyList(),emptyList(),emptyList()),3.0,
            {error("Unexpected token read")})
        assertEquals(raw.start,out.segments.single().start,0.0)
        assertEquals(raw.end,out.segments.single().end,0.0)
        assertTrue(out.segments.single().words.isEmpty())
        assertEquals(3.0,out.lastSpeechTimestamp,0.0)
    }
    @Test fun refusesMissingTokenOrPaddedPath() {
        val raw=StudioClassicFasterWordTiming.RawSegment(listOf(10),0.0,1.0)
        val good=StudioClassicFasterWordTiming.Input(0,100,listOf(raw),listOf(10),listOf(.5f),path(1,50))
        assertThrows(IllegalArgumentException::class.java){StudioClassicFasterWordTiming.timed(good.copy(text=listOf(12)),0.0,::token)}
        assertThrows(IllegalArgumentException::class.java){StudioClassicFasterWordTiming.timed(good.copy(path=path(1,51)),0.0,::token)}
        assertThrows(IllegalArgumentException::class.java){StudioClassicFasterWordTiming.timed(good.copy(probabilities=emptyList()),0.0,::token)}
    }
}
