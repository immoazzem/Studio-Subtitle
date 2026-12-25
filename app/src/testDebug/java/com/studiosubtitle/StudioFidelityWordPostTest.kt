package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioFidelityWordPostTest {
    private val p=StudioFidelityWordPost
    private val ts=p.TS
    private fun w(t:String,id:Int,start:Int,end:Int,prob:Double=.75)=
        StudioFidelityTinyAlignment.Word(t,listOf(id),start,end,prob)
    @Test fun unfinishedTextIsNotSentToAlignment(){
        val ids=listOf(ts,10,ts+25,ts+25,11)
        val q=p.commit(ids,57,100)
        assertEquals(listOf(10),q.text);assertEquals(listOf(ts+25,11),q.pending);assertFalse(q.single)
        assertEquals(107,q.cursor)
        val out=p.attach(q,listOf(w("前",10,0,20)),.3)
        assertEquals(97,out.nextSeek);assertEquals(.97,out.lastSpeech,1e-12)
    }
    @Test fun punctuationKeepsTheReceivingTimeAndProbability(){
        val ids=listOf(ts,1,2,3,ts+40)
        val words=listOf(w(" (",1,0,2,.1),w("日",2,2,15,.8),w("。",3,15,20,.4))
        val out=p.attach(p.commit(ids,100,100),words,1.0).segments.single()
        assertEquals(1,out.words.size);val v=out.words.single()
        assertEquals(" (日。",v.text);assertEquals(.8,v.prob,0.0);assertEquals(1.04,v.start,0.0);assertEquals(1.30,v.end,0.0)
        assertEquals(listOf(" (","日","。"),words.map{it.text})
    }
    @Test fun punctuationWhichStraddlesSegmentUsesWholeWordAndDoesNotMoveSourceIds(){
        val q=p.commit(listOf(ts,1,ts+4,ts+4,2,3,ts+12),0,100)
        val out=p.attach(q,listOf(w("甲",1,0,3),w("。",2,3,4),w("乙",3,4,12)),0.0)
        assertEquals(listOf(listOf("甲。"),listOf("乙")),out.segments.map{s->s.words.map{it.text}})
        assertEquals(listOf(ts,1,ts+4),out.segments[0].source.tokens)
        assertEquals(listOf(ts+4,2,3,ts+12),out.segments[1].source.tokens)
    }
    @Test fun leadingLongWordAfterGapIsShortenedWithoutExtendingInput(){
        val ids=listOf(ts,10,11,12,13,ts+140)
        val out=p.attach(p.commit(ids,1000,300),listOf(w("長",10,0,110),w("短",11,110,120),w("日",12,120,130),w("語",13,130,140)),0.0)
        assertEquals(11.8,out.segments.single().words.first().start,1e-12)
        assertEquals(1300,out.nextSeek)
    }
    @Test fun mismatchedCommittedTextRefused(){
        val q=p.commit(listOf(ts,10,ts+25,ts+25,11),0,100)
        assertThrows(IllegalArgumentException::class.java){p.attach(q,listOf(w("前",10,0,1),w("後",11,1,3)),0.0)}
    }
}
