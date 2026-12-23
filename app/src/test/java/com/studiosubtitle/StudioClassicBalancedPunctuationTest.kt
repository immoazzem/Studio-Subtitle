package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioClassicBalancedPunctuationTest {
    private fun words(vararg text:String)=text.mapIndexed{i,t->
        StudioClassicBalancedWords.Word(listOf(i+1),t,i*20,(i+1)*20,(i+1)*.1)
    }
    @Test fun exactPrependAndAppendPreserveMeasuredRecipientMetadataAndSlots() {
        val src=words(" ("," [","日本","。","！","次")
        val out=StudioClassicBalancedPunctuation.merge(src)
        assertEquals(listOf("",""," ( [日本。！","","","次"),out.map{it.text})
        assertEquals(listOf(emptyList(),emptyList(),listOf(1,2,3,4,5),emptyList(),emptyList(),listOf(6)),out.map{it.ids})
        assertEquals(src.map{Triple(it.startMs,it.endMs,it.confidence)},out.map{Triple(it.startMs,it.endMs,it.confidence)})
        assertEquals(listOf(" ("," [","日本","。","！","次"),src.map{it.text})
    }
    @Test fun exactPythonSubstringWhitespaceAndDefaultPunctuation() {
        val src=words(" \u0085(","日本","!！","次 ","。","「","東京","」")
        val out=StudioClassicBalancedPunctuation.merge(src)
        assertEquals(listOf(""," \u0085(日本!！","","次 ","。","「","東京","」"),out.map{it.text})
        assertEquals(src.flatMap{it.ids},out.flatMap{it.ids})
        assertEquals(words("次","。!"),StudioClassicBalancedPunctuation.merge(words("次","。!")))
    }
    @Test fun punctuationOnlyAndEmptyRemainWellDefined() {
        assertTrue(StudioClassicBalancedPunctuation.merge(emptyList()).isEmpty())
        val src=words("。")
        assertEquals(src,StudioClassicBalancedPunctuation.merge(src))
        assertEquals(listOf("日本",""),StudioClassicBalancedPunctuation.merge(words("日本","")).map{it.text})
    }
    @Test fun cancellationPropagatesAndInputUnchanged() {
        val src=words(" (","日本","。")
        assertThrows(IllegalStateException::class.java){
            StudioClassicBalancedPunctuation.merge(src,checkCancelled={throw IllegalStateException("stop")})
        }
        assertEquals(listOf(" (","日本","。"),src.map{it.text})
    }
}
