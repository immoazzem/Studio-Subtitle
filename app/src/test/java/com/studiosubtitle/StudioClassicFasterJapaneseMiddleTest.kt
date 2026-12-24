package com.studiosubtitle

import java.io.File
import java.util.Base64
import java.util.zip.GZIPInputStream
import org.junit.Assert.*
import org.junit.Test

class StudioClassicFasterJapaneseMiddleTest {
    private fun parse(s:String)=s.split('/').filter{it.isNotEmpty()}.map{seg->
        seg.split(';').map{row->
            val p=row.split(',');require(p.size==7)
            val w=StudioClassicFasterWordTiming.Word(p[1].split('.').map(String::toInt),
                String(Base64.getDecoder().decode(p[0]),Charsets.UTF_8),p[2].toDouble(),p[3].toDouble(),p[4].toDouble())
            StudioClassicFasterJapaneseMiddle.LockedWord(w,p[5]=="1",p[6]=="1")
        }
    }

    @Test fun pinnedMiddleOperationsAtEverySnapshot(){
        val external=System.getProperty("studio.faster.japanese.middle.fixture")
        val fixture=if(external!=null)File(external).inputStream() else GZIPInputStream(
            requireNotNull(javaClass.getResourceAsStream("/japanese-dialogue-middle-cases.tsv.gz")))
        var count=0
        fixture.bufferedReader(Charsets.UTF_8).useLines{lines->
            lines.filter{it.isNotEmpty()&&!it.startsWith("#")}.forEach{line->
                val p=line.split('\t');assertEquals(p[0],13,p.size)
                val raw=parse(p[1])
                require(raw.flatten().none{it.left||it.right})
                val cues=raw.map{StudioClassicFasterRegroup.Cue(it.map{w->w.word})}
                val got=StudioClassicFasterJapaneseMiddle.applyIndependent(cues,120L*16000,true,true)
                assertEquals(p[0],12,got.stages.size)
                for(k in 0..11)assertEquals("${p[0]} stage $k",parse(p[k+1]),got.stages[k])
                assertEquals(raw.flatten().map{it.word},got.stages.last().flatten().map{it.word})
                assertTrue(got.rawCoverageValid);count++
            }
        }
        assertEquals(if(external!=null)128 else 12,count)
    }

    @Test fun inheritedFlagsAndSourceIdentityStayExplicit(){
        val w=StudioClassicFasterWordTiming.Word(listOf(1),"「本文",0.0,2.0,.9)
        val cues=listOf(StudioClassicFasterRegroup.Cue(listOf(w)))
        val r=StudioClassicFasterJapaneseMiddle.applyIndependent(cues,16000,false,false)
        assertFalse(r.rawCoverageValid);assertFalse(r.sourceBoundariesValid)
        assertEquals(cues,r.rawInput)
        assertTrue(r.stages.last().single().single().left)
    }
}
