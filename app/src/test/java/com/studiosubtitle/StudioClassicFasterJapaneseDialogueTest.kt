package com.studiosubtitle

import java.io.File
import java.io.InputStream
import java.util.Base64
import java.util.zip.GZIPInputStream
import org.junit.Assert.*
import org.junit.Test

class StudioClassicFasterJapaneseDialogueTest {
    private fun parse(text:String):List<StudioClassicFasterRegroup.Cue> =
        text.split('/').filter{it.isNotEmpty()}.map { segment->
            StudioClassicFasterRegroup.Cue(segment.split(';').map { line->
                val p=line.split(',');require(p.size==5)
                StudioClassicFasterWordTiming.Word(p[1].split('.').map(String::toInt),
                    String(Base64.getDecoder().decode(p[0]),Charsets.UTF_8),p[2].toDouble(),p[3].toDouble(),p[4].toDouble())
            })
        }
    private fun input(cues:List<StudioClassicFasterRegroup.Cue>,complete:Boolean=true,safe:Boolean=true)=
        StudioClassicFasterRegroup.Result(listOf(cues),complete,safe)

    @Test fun pinnedPrefixMatchesAllOperationsAndRetainsRaw(){
        val external=System.getProperty("studio.faster.japanese.prefix.fixture")
        val fixture:InputStream=if(external!=null)File(external).inputStream() else GZIPInputStream(
            requireNotNull(javaClass.getResourceAsStream("/japanese-dialogue-prefix-cases.tsv.gz")))
        var n=0
        fixture.bufferedReader(Charsets.UTF_8).useLines{lines->
            lines.filter{it.isNotEmpty()&&!it.startsWith("#")}.forEach{line->
                val p=line.split('\t');assertEquals(p[0],9,p.size)
                val raw=parse(p[1])
                val result=StudioClassicFasterJapaneseDialogue.prefix(input(raw),120L*16000)
                assertEquals(p[0],8,result.stages.size)
                for(k in 0..7)assertEquals("${p[0]} stage $k",parse(p[k+1]),result.stages[k])
                assertEquals(raw,result.raw)
                assertTrue(result.rawCoverageValid)
                val removed=result.removed.map{it.cueIndex to it.wordIndex}.toSet()
                assertEquals(result.removed.size,removed.size)
                val originalUnremoved=raw.flatMapIndexed{ci,c->c.words.filterIndexed{wi,_->(ci to wi) !in removed}}
                assertEquals(originalUnremoved,result.cleaned.flatMap{it.words})
                for(r in result.removed)assertEquals(r.word,raw[r.cueIndex].words[r.wordIndex])
                n++
            }
        }
        assertEquals(if(external!=null)128 else 12,n)
    }

    @Test fun exactFillersOnlyAndAsciiSuffixRemoval(){
        fun w(i:Int,t:String)=StudioClassicFasterWordTiming.Word(listOf(i),t,i.toDouble(),i+.1,.9)
        val raw=listOf(StudioClassicFasterRegroup.Cue(listOf(w(1," うん! "),w(2,"うん。"),w(3,"いうん"),w(4,"はい?!"),w(5,"はい？"))))
        val r=StudioClassicFasterJapaneseDialogue.prefix(input(raw),160000)
        assertEquals(listOf(1,4),r.removed.map{it.word.ids.single()})
        assertEquals(listOf(2,3,5),r.cleaned.flatMap{it.ids})
        assertEquals(listOf(1,2,3,4,5),r.raw.flatMap{it.ids})
        assertTrue(r.rawCoverageValid)
    }

    @Test fun inheritedFlagsFailClosedWithoutDroppingRaw(){
        val c=listOf(StudioClassicFasterRegroup.Cue(listOf(StudioClassicFasterWordTiming.Word(listOf(8),"です",0.0,2.0,.9))))
        val r=StudioClassicFasterJapaneseDialogue.prefix(input(c,complete=false,safe=false),16000)
        assertFalse(r.rawCoverageValid);assertFalse(r.sourceBoundariesValid)
        assertEquals(c,r.raw)
    }
}
