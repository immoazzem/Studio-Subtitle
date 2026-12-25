package com.studiosubtitle
import org.junit.Assert.*
import org.junit.Test

class StudioFidelityMultiWindowTest {
    private val p=StudioFidelityWordPost
    private val ts=50364
    private val dec:(List<Int>)->String={ids->ids.filter{it<50257}.joinToString(""){when(it){10->"甲";11->"乙";else->" "}}}
    private fun commit(x:StudioFidelityMultiWindow,ids:List<Int>,ticks:List<Int>,temp:Double=0.0) {
        val win=p.commit(ids,x.seek,x.frames)
        val raw=win.text.mapIndexed{i,t->StudioFidelityTinyAlignment.Word(dec(listOf(t)),listOf(t),ticks[2*i],ticks[2*i+1],.75)}
        x.commit(win,p.attach(win,raw,x.lastSpeech),temp,dec)
    }
    @Test fun pendingTailIsReconsideredNotAppendedTwice() {
        val x=StudioFidelityMultiWindow(4305)
        val w=p.commit(listOf(ts,10,ts+1000,ts+1000,11),0,x.frames)
        assertEquals(listOf(ts+1000,11),w.pending)
        commit(x,listOf(ts,10,ts+1000,ts+1000,11),listOf(2,1000))
        assertEquals(2000,x.seek)
        assertTrue(x.prompt.isEmpty());assertEquals(listOf(ts,10,ts+1000),x.history)
        commit(x,listOf(ts,11,ts+1100),listOf(1,1100))
        assertEquals(4305,x.seek);assertEquals(listOf(0,2000),x.segments.map{it.seek})
        assertEquals(listOf(10,11),x.history.filter{it<50257})
        assertEquals(0,x.frames)
    }
    @Test fun thresholdEqualityAndHighConfidenceRescue() {
        val x=StudioFidelityMultiWindow(4305)
        assertFalse(x.skip(.72,-1.1));assertFalse(x.skip(.9,-.99))
        assertTrue(x.skip(.9,-1.0));assertEquals(3000,x.seek);assertEquals(1305,x.frames)
        assertEquals(0.0,x.lastSpeech,0.0);assertTrue(x.segments.isEmpty())
        assertTrue(x.skip(.99,-2.0));assertEquals(4305,x.seek)
    }
    @Test fun promptContainsAcceptedTimestampIdsOnlyWhenConditionEnabled() {
        val x=StudioFidelityMultiWindow(9000,true)
        commit(x,listOf(ts,10,ts+400),listOf(50,400),.5)
        assertEquals(listOf(ts,10,ts+400),x.prompt)
        assertTrue(x.skip(.91,-1.1));assertEquals(0,x.resetSince)
        commit(x,listOf(ts,11,ts+500),listOf(10,500),.51)
        assertTrue(x.prompt.isEmpty());assertEquals(6,x.resetSince);assertEquals(9000,x.seek)
    }
    @Test fun whitespaceAndInstantaneousSegmentsRemainButCannotLeakIntoPrompt(){
        val x=StudioFidelityMultiWindow(6100,true)
        commit(x,listOf(ts,12,ts+100),listOf(10,100))
        commit(x,listOf(ts,10,ts+100),listOf(100,100))
        assertEquals(listOf(0,1),x.segments.map{it.id})
        assertTrue(x.segments.all{it.text=="" && it.tokens.isEmpty() && it.words.isEmpty()})
        assertTrue(x.prompt.isEmpty());assertEquals(32.0,x.lastSpeech,1e-12)
    }
    @Test fun nonAdvancingWindowDoesNotInventProgress() {
        val x=StudioFidelityMultiWindow(4305)
        val q=p.commit(listOf(ts,ts,ts),0,3000)
        assertThrows(IllegalStateException::class.java){x.commit(q,p.attach(q,emptyList(),0.0),0.0,dec)}
        assertEquals(0,x.seek);assertTrue(x.history.isEmpty())
    }
}
