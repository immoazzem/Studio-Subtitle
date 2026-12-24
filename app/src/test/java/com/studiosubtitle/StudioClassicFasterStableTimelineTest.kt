package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioClassicFasterStableTimelineTest {
    private fun word(id:Int,t:String,start:Double,end:Double)=StudioClassicFasterWordTiming.Word(listOf(id),t,start,end,.9)
    private fun seg(vararg words:StudioClassicFasterWordTiming.Word)=StudioClassicFasterStableTimeline.Segment(
        words.flatMap{it.ids},words.toList(),words.firstOrNull()?.start?:0.0,words.lastOrNull()?.end?:0.0)
    private fun span(a:Long,b:Long)=StudioClassicSpeechMap.Span(a,b)
    private fun silence(a:Double,b:Double)=StudioClassicFasterStableTimeline.Silence(a,b)

    @Test fun sourceRestoreUsesOneMidpointChunkAndEndBoundary() {
        val source=listOf(seg(word(10,"A",.09,.11)),StudioClassicFasterStableTimeline.Segment(emptyList(),emptyList(),.0,.1))
        val out=StudioClassicFasterStableTimeline.restore(source,listOf(span(1600,3200),span(4800,6400)),6400)
        assertEquals(.29,out[0].words.single().start,0.0)
        assertEquals(.31,out[0].words.single().end,0.0)
        assertEquals(.1,out[1].start,0.0)
        assertEquals(.2,out[1].end,0.0)
    }
    @Test fun overhangIsVisibleNotClampedToSource() {
        val words=listOf(seg(word(10,"話",.19,.23)))
        val out=StudioClassicFasterStableTimeline.process(words,listOf(span(1600,3200),span(4800,6400)),6400, emptyList())
        assertEquals(.43,out.restored.single().words.single().end,0.0)
        assertFalse(out.sourceBoundariesValid)
    }
    @Test fun orderUsesStableTsBacktrackingAndKeepsText() {
        val input=listOf(seg(word(10,"A",.1,.3),word(11,"B",.2,.25),word(12,"C",.28,.4)))
        val out=StudioClassicFasterStableTimeline.forceOrder(input).segments.single()
        assertEquals(listOf(.1,.25,.28),out.words.map{it.start})
        assertEquals(listOf(.25,.25,.4),out.words.map{it.end})
        assertEquals(listOf(10,11,12),out.words.flatMap{it.ids})
    }
    @Test fun separateProbabilityMaskAndExactEndClip() {
        val out=StudioClassicFasterStableTimeline.maskTimings(1100,floatArrayOf(.1f,.25f,.2f))
        assertEquals(listOf(silence(0.0,.032),silence(.064,.069)),out)
        assertEquals(emptyList<StudioClassicFasterStableTimeline.Silence>(),
            StudioClassicFasterStableTimeline.maskTimings(1024,floatArrayOf(.25f,1f)))
        assertThrows(IllegalArgumentException::class.java){
            StudioClassicFasterStableTimeline.maskTimings(1024,floatArrayOf(.1f,.2f,.2f))
        }
    }
    @Test fun silenceAdjustmentMatchesDefaultWordPositionAndMinDuration() {
        val out=StudioClassicFasterStableTimeline.adjustSilence(
            listOf(seg(word(10,"A",.12,.4),word(11,"B",.4,.7))),
            listOf(silence(.1,.18),silence(.5,.8)))
        assertEquals(.18,out.single().words[0].start,0.0)
        assertEquals(.5,out.single().words[1].end,0.0)
        val contained=StudioClassicFasterStableTimeline.adjustSilence(
            listOf(seg(word(10,"A",0.0,.5),word(11,"B",.7,.8))), listOf(silence(.02,.48)))
        assertEquals(.4,contained.single().words[0].start,0.0)
        // punctuation at an interior word still prefers original start, not the end.
        val punc=StudioClassicFasterStableTimeline.adjustSilence(
            listOf(seg(word(10,"A」",.1,.5),word(11,"B",.7,.8))),listOf(silence(.3,.6)))
        assertEquals(.3,punc.single().words[0].end,0.0)
    }
    @Test fun discardedWordlessTextReportedAsIncomplete() {
        val source=listOf(seg(word(10,"A",0.0,.1)),
            StudioClassicFasterStableTimeline.Segment(listOf(11),emptyList(),.1,.2))
        val out=StudioClassicFasterStableTimeline.process(source,listOf(span(0,6400)),6400,emptyList())
        assertEquals(listOf(11),out.omitted.single().tokens)
        assertFalse(out.allTextCovered)
    }
    @Test fun pinnedStableTsTimelineDifferential() {
        val stream=requireNotNull(javaClass.getResourceAsStream("/stable-timeline-cases.tsv.gz"))
        val rows=java.util.zip.GZIPInputStream(stream).bufferedReader().use{it.readLines().filterNot{line->line.startsWith("#")}}
        assertEquals(128,rows.size)
        fun ids(s:String)=if(s.isEmpty())emptyList()else s.split('.').map(String::toInt)
        fun parseSegments(s:String):List<StudioClassicFasterStableTimeline.Segment> {
            if(s.isEmpty())return emptyList()
            return s.split('/').map { segment->
                val (a,b)=segment.split(':',limit=2)
                val head=a.split(',')
                val words=if(b.isEmpty())emptyList()else b.split(';').map{w->
                    val f=w.split(',')
                    StudioClassicFasterWordTiming.Word(ids(f[1]),f[0],f[2].toDouble(),f[3].toDouble(),f[4].toDouble())
                }
                StudioClassicFasterStableTimeline.Segment(ids(head[2]),words,head[0].toDouble(),head[1].toDouble())
            }
        }
        for(row in rows){
            val f=row.split('\t')
            assertEquals(row.take(20),12,f.size)
            val name=f[0];val samples=f[1].toLong()
            val spans=f[2].split(';').map { s -> val (a,b)=s.split(',').map(String::toLong);span(a,b) }
            val probs=f[3].split(',').map(String::toFloat).toFloatArray()
            val input=parseSegments(f[4])
            val expectedSilence=if(f[5].isEmpty())emptyList()else f[5].split(';').map{p->
                val (a,b)=p.split(',').map(String::toDouble);silence(a,b)
            }
            val actualSilence=StudioClassicFasterStableTimeline.maskTimings(samples,probs)
            assertEquals("$name mask",expectedSilence,actualSilence)
            assertEquals("$name source restore",parseSegments(f[6]),StudioClassicFasterStableTimeline.restore(input,spans,samples))
            if(f[7]=="ERROR"){
                assertThrows(name,IllegalArgumentException::class.java){
                    StudioClassicFasterStableTimeline.process(input,spans,samples,actualSilence)
                }
            }else{
                val out=StudioClassicFasterStableTimeline.process(input,spans,samples,actualSilence)
                assertEquals("$name force order",parseSegments(f[8]),out.ordered)
                assertEquals("$name silence adjustment",parseSegments(f[9]),out.adjusted)
                assertEquals("$name omitted empty segments",parseSegments(f[10]),out.omitted)
                assertEquals("$name text coverage flag",f[11][0]=='1',out.allTextCovered)
                assertEquals("$name original time bounds",f[11][1]=='1',out.sourceBoundariesValid)
            }
        }
    }
}
