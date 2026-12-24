package com.studiosubtitle

import java.io.File
import java.io.InputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import org.junit.Assert.*
import org.junit.Test

class StudioClassicFasterRegroupTest {
    private fun parse(text:String):List<List<StudioClassicFasterWordTiming.Word>> =
        text.split('/').filter{it.isNotEmpty()}.map { segment->
            segment.split(';').map { line->
                val p=line.split(',')
                require(p.size==5)
                StudioClassicFasterWordTiming.Word(p[1].split('.').map(String::toInt),
                    String(Base64.getDecoder().decode(p[0]),Charsets.UTF_8),p[2].toDouble(),p[3].toDouble(),p[4].toDouble())
            }
        }
    private fun input(words:List<List<StudioClassicFasterWordTiming.Word>>,safe:Boolean=true,complete:Boolean=true):StudioClassicFasterStableTimeline.Result {
        val segments=words.map { w->StudioClassicFasterStableTimeline.Segment(w.flatMap{it.ids},w,w.first().start,w.last().end)}
        return StudioClassicFasterStableTimeline.Result(segments,segments,segments,emptyList(),complete,safe)
    }
    @Test fun matchesPinnedDefaultAllStages(){
        val external=System.getProperty("studio.faster.regroup.fixture")
        val fixture:InputStream=if(external!=null)File(external).inputStream() else GZIPInputStream(
            requireNotNull(javaClass.getResourceAsStream("/stable-default-regroup-cases.tsv.gz")))
        var n=0
        fixture.bufferedReader(Charsets.UTF_8).useLines { lines->
            lines.filter{it.isNotEmpty()&&!it.startsWith("#")}.forEach { line->
                val p=line.split('\t');assertEquals(p[0],8,p.size)
                val original=parse(p[1])
                val result=StudioClassicFasterRegroup.apply(input(original),120L*16000)
                assertEquals(p[0],7,result.stages.size)
                for(k in 0..6){
                    val expected=parse(p[k+1]);val got=result.stages[k].map{it.words}
                    assertEquals("${p[0]} stage $k",expected,got)
                }
                assertTrue(result.complete);n++
            }
        }
        assertEquals(if(external!=null)160 else 12,n)
    }
    @Test fun textAndBoundsGateCannotRecoverLostOrUnboundedSource(){
        val words=listOf(listOf(StudioClassicFasterWordTiming.Word(listOf(3),"語",0.0,1.2,.875)))
        val r=StudioClassicFasterRegroup.apply(input(words,safe=false,complete=false),16000)
        assertFalse(r.complete);assertFalse(r.sourceBoundariesValid)
        assertEquals("語",r.cues.single().text)
    }
}
