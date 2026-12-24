package com.studiosubtitle

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class StudioClassicCommittedTimingTest {
    private fun partial(withTail:Boolean):StudioClassicBalancedWords.CommittedResult {
        val decoded=StudioClassicCommittedAlignment.parse(File("partial.cta2").readBytes(),201)
        val ids=if(withTail)decoded.generation.ids else listOf(50364,11)
        val raw=decoded.copy(generation=decoded.generation.copy(ids=ids),
            plan=StudioClassicCommittedAlignment.plan(ids,201),path=(0..39).map{0 to it}+(40..99).map{1 to it})
        return StudioClassicBalancedWords.CommittedResult(raw,StudioClassicBalancedWords.mapCommitted(raw){"日".toByteArray()})
    }
    @Test fun measuredLastWordOverridesPartialAndNoCutSeek() {
        for(tail in listOf(true,false)){
            val result=StudioClassicCommittedTiming.measure(partial(tail),3000,30.0)
            assertEquals(3080L,result.nextFrame)
            assertEquals(30.8,result.lastSpeechTimestamp,0.0000001)
            assertEquals(listOf(11),result.smoothing.segments.flatMap{it.words}.flatMap{it.slot.merged.ids})
            assertEquals(if(tail)listOf(22)else emptyList<Int>(),result.pending)
        }
    }
    @Test fun realTerminalRetainsFullSeekAndMeasuredWordsAtOffset() {
        val raw=StudioClassicCommittedAlignment.parse(File("actual-terminal.cta2").readBytes(),900)
        val words=StudioClassicBalancedWords.mapCommittedVerifiedVocabulary(File("../studio-long-qa/model"),raw)
        val a=StudioClassicCommittedTiming.measure(words,0,0.0)
        val b=StudioClassicCommittedTiming.measure(words,3000,30.0)
        assertEquals(900L,a.nextFrame);assertEquals(3900L,b.nextFrame)
        assertEquals(listOf(1680L to 5360L,5360L to 8980L),a.smoothing.segments.map{Math.round(it.startSeconds*1000) to Math.round(it.endSeconds*1000)})
        assertEquals(a.smoothing.segments.map{Math.round(it.startSeconds*1000)+30000 to Math.round(it.endSeconds*1000)+30000},
                     b.smoothing.segments.map{Math.round(it.startSeconds*1000) to Math.round(it.endSeconds*1000)})
        assertEquals(44,b.smoothing.segments.flatMap{it.words}.flatMap{it.slot.merged.ids}.size)
    }
    @Test fun invalidWordCoverageCannotAdvance() {
        val p=partial(true)
        for(w in listOf(emptyList(),p.words.map{it.copy(ids=listOf(22))},p.words.map{it.copy(startMs=-1)},p.words.map{it.copy(endMs=5000)})){
            assertThrows(RuntimeException::class.java){StudioClassicCommittedTiming.measure(p.copy(words=w),3000,30.0)}
        }
    }
    @Test fun emptyPendingOnlyAndCappedAreNotMeasuredCompletion() {
        for((name,n) in listOf("empty" to 8,"pending-only" to 8,"capped" to 201,"substride" to 1)){
            val raw=StudioClassicCommittedAlignment.parse(File(name+".cta2").readBytes(),n)
            val words=StudioClassicBalancedWords.mapCommittedVerifiedVocabulary(File("missing"),raw)
            assertThrows(RuntimeException::class.java){StudioClassicCommittedTiming.measure(words,0,0.0)}
        }
    }
    @Test fun finalSeekTiesEvenAndTerminalPolicy() {
        assertEquals(112L,StudioClassicCommittedTiming.finalSeek(0,200,100,false,1.125))
        assertEquals(138L,StudioClassicCommittedTiming.finalSeek(0,200,100,false,1.375))
        assertEquals(200L,StudioClassicCommittedTiming.finalSeek(0,200,200,true,1.015))
        assertThrows(IllegalArgumentException::class.java){StudioClassicCommittedTiming.finalSeek(0,200,100,false,0.004)}
        assertThrows(IllegalArgumentException::class.java){StudioClassicCommittedTiming.finalSeek(0,200,100,false,2.1)}
    }
}
