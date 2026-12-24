package com.studiosubtitle

import java.io.File
import java.util.Base64
import java.util.zip.GZIPInputStream
import org.junit.Assert.*
import org.junit.Test

class StudioClassicFasterSegmentSrtTest {
    private fun parse(text:String)=text.split('/').filter{it.isNotEmpty()}.map { segment->
        StudioClassicFasterRegroup.Cue(segment.split(';').map { row->
            val p=row.split(',');require(p.size==5)
            StudioClassicFasterWordTiming.Word(p[1].split('.').map(String::toInt),
                String(Base64.getDecoder().decode(p[0]),Charsets.UTF_8),p[2].toDouble(),p[3].toDouble(),p[4].toDouble())
        })
    }
    @Test fun exactPinnedSegmentOnlySrtBytesAndRawUnchanged(){
        val external=System.getProperty("studio.faster.segment.srt.fixture")
        val fixture=if(external!=null)File(external).inputStream() else GZIPInputStream(
            requireNotNull(javaClass.getResourceAsStream("/segment-srt-cases.tsv.gz")))
        var count=0
        fixture.bufferedReader(Charsets.UTF_8).useLines{lines->
            lines.filter{it.isNotEmpty()&&!it.startsWith("#")}.forEach{line->
                val p=line.split('\t');assertEquals(p[0],3,p.size)
                val raw=parse(p[1]);val original=raw.toList()
                val expected=String(Base64.getDecoder().decode(p[2]),Charsets.UTF_8)
                val got=StudioClassicFasterSegmentSrt.formatIndependent(raw,120L*16000,true,true)
                    as StudioClassicFasterSegmentSrt.Candidate
                assertEquals(p[0],expected,got.text)
                assertEquals(original,raw)
                assertEquals(original,got.raw)
                count++
            }
        }
        assertEquals(if(external!=null)120 else 12,count)
    }
    @Test fun invalidSourceOrMissingTextGateNeverProducesCandidate(){
        fun w(i:Int,start:Double,end:Double)=StudioClassicFasterWordTiming.Word(listOf(i),"語",start,end,.9)
        val valid=listOf(StudioClassicFasterRegroup.Cue(listOf(w(1,0.0,.1))))
        val outside=listOf(StudioClassicFasterRegroup.Cue(listOf(w(1,0.0,1.001))))
        val overlap=listOf(StudioClassicFasterRegroup.Cue(listOf(w(1,0.0,.2),w(2,.1,.3))))
        val fractional=listOf(StudioClassicFasterRegroup.Cue(listOf(w(1,0.0,.1001))))
        assertTrue(StudioClassicFasterSegmentSrt.formatIndependent(valid,16000,false,true) is StudioClassicFasterSegmentSrt.Blocked)
        assertTrue(StudioClassicFasterSegmentSrt.formatIndependent(valid,16000,true,false) is StudioClassicFasterSegmentSrt.Blocked)
        for(c in listOf(outside,overlap,fractional))assertTrue(StudioClassicFasterSegmentSrt.formatIndependent(c,16000,true,true) is StudioClassicFasterSegmentSrt.Blocked)
    }
}
