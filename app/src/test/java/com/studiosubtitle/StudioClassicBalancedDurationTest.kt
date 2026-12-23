package com.studiosubtitle
import org.junit.Assert.*
import org.junit.Test

class StudioClassicBalancedDurationTest {
    private fun w(text:String,start:Int,end:Int,id:Int=1)=StudioClassicBalancedWords.Word(listOf(id),text,start,end,.5)
    @Test fun longSentenceEndsAndFollowingWordsUseCappedMedianWithoutMutatingRaw() {
        val raw=listOf(w("。",0,2000),w("。",2000,4000),w("次",4000,6000),
            w("語",6000,6200),w("文",6200,6400),w("字",6400,6600),w("無",6600,6600))
        val r=StudioClassicBalancedDuration.adjust(raw)
        assertEquals(.7,r.medianDurationSeconds,0.0); assertEquals(1.4,r.maxDurationSeconds,0.0)
        assertEquals(0.0,r.words[0].startSeconds,0.0); assertEquals(2.0,r.words[0].endSeconds,0.0)
        assertEquals(2.0,r.words[1].startSeconds,0.0); assertEquals(3.4,r.words[1].endSeconds,1e-15)
        assertEquals(4.6,r.words[2].startSeconds,1e-15); assertEquals(6.0,r.words[2].endSeconds,0.0)
        assertEquals(raw,r.words.map{it.measured}); assertEquals(4000,raw[1].endMs)
        assertEquals(6600,raw.last().endMs)
    }
    @Test fun nonzeroEvenMedianUsesSecondsBeforeTruncation() {
        val r=StudioClassicBalancedDuration.adjust(listOf(w("無",0,0),w("あ",0,200),w("い",200,600)))
        assertEquals(.3,r.medianDurationSeconds,1e-15); assertEquals(.6,r.maxDurationSeconds,1e-15)
        assertEquals(.2,r.words[2].startSeconds,0.0); assertEquals(.6,r.words[2].endSeconds,0.0)
    }
    @Test fun emptyAndZeroDurationWordsRetainMeasurements() {
        assertEquals(0.0,StudioClassicBalancedDuration.adjust(emptyList()).maxDurationSeconds,0.0)
        val raw=listOf(w("。",0,0),w("",0,0))
        val r=StudioClassicBalancedDuration.adjust(raw)
        assertEquals(0.0,r.medianDurationSeconds,0.0); assertEquals(raw,r.words.map{it.measured})
        assertTrue(r.words.all{it.startSeconds==0.0 && it.endSeconds==0.0})
    }
    @Test fun punctuationRequiresSubstringNotAnyCharacterAndNoGeneralWordClipping() {
        val raw=listOf(w("語",0,200),w("。次",200,2200),w("単語",2200,4200),
            w("字",4200,4400),w("文",4400,4600),w("末",4600,4800))
        val r=StudioClassicBalancedDuration.adjust(raw)
        assertEquals(2.2,r.words[1].endSeconds,0.0); assertEquals(2.2,r.words[2].startSeconds,0.0)
        assertEquals(4.2,r.words[2].endSeconds,0.0)
    }
    @Test fun cancellationPropagates() {
        assertThrows(IllegalStateException::class.java){StudioClassicBalancedDuration.adjust(listOf(w("x",0,20)),checkCancelled={error("stop")})}
    }
}
