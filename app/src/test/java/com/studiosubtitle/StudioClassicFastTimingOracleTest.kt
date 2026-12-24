package com.studiosubtitle

import java.util.Base64
import java.util.zip.GZIPInputStream
import org.junit.Assert.*
import org.junit.Test

class StudioClassicFastTimingOracleTest {
    private fun rows(name:String)=GZIPInputStream(requireNotNull(javaClass.getResourceAsStream("/$name"))).
        bufferedReader().use{it.readLines().filterNot{line->line.startsWith("#")}}
    private fun ids(s:String)=if(s.isEmpty())emptyList()else s.split('.').map(String::toInt)
    private fun parseSegments(s:String):List<StudioClassicFasterStableTimeline.Segment>{
        if(s.isEmpty())return emptyList()
        return s.split('/').map{piece->
            val (a,b)=piece.split(':',limit=2);val h=a.split(',')
            val words=if(b.isEmpty())emptyList()else b.split(';').map{w->
                val f=w.split(',')
                StudioClassicFasterWordTiming.Word(ids(f[1]),f[0],f[2].toDouble(),f[3].toDouble(),f[4].toDouble())
            }
            StudioClassicFasterStableTimeline.Segment(ids(h[2]),words,h[0].toDouble(),h[1].toDouble())
        }
    }
    private fun groups(s:String)=if(s.isEmpty())emptyList()else s.split('/').map{segment->
        StudioClassicFasterRegroup.Cue(segment.split(';').map{word->
            val f=word.split(',')
            StudioClassicFasterWordTiming.Word(ids(f[1]),String(Base64.getDecoder().decode(f[0]),Charsets.UTF_8),
                f[2].toDouble(),f[3].toDouble(),f[4].toDouble())
        })
    }
    @Test fun pinnedSourceRestoreSilenceForceOrderAndAllRegroupStagesAtEachFastProfile(){
        val cases=rows("fast-profile-timing.tsv.gz")
        assertEquals(96,cases.size)
        var eligible=0
        val counts=mutableMapOf<StudioClassicFastPlan.Sensitivity,Int>()
        for(row in cases){
            val f=row.split('\t')
            val s=StudioClassicFastPlan.Sensitivity.valueOf(f[0]); val name=f[0]+"/"+f[1]
            counts[s]=(counts[s]?:0)+1
            val n=f[2].toLong()
            val spans=f[3].split(';').map{part->val (a,b)=part.split(',').map(String::toLong);StudioClassicSpeechMap.Span(a,b)}
            val probs=f[4].split(',').map(String::toFloat).toFloatArray()
            val input=parseSegments(f[5])
            val mask=if(f[6].isEmpty())emptyList()else f[6].split(';').map{p->
                val (a,b)=p.split(',').map(String::toDouble);StudioClassicFasterStableTimeline.Silence(a,b)
            }
            val actual=StudioClassicFasterStableTimeline.maskTimings(n,probs,StudioClassicFastPlan.profile(s).stableSilenceThreshold)
            assertEquals("$name mask",mask,actual)
            assertEquals("$name restore",parseSegments(f[7]),StudioClassicFasterStableTimeline.restore(input,spans,n))
            if(f[8]=="ERROR"){
                assertThrows(name,IllegalArgumentException::class.java){StudioClassicFasterStableTimeline.process(input,spans,n,mask)}
            }else{
                val out=StudioClassicFasterStableTimeline.process(input,spans,n,mask)
                assertEquals("$name order",parseSegments(f[9]),out.ordered)
                assertEquals("$name adjust",parseSegments(f[10]),out.adjusted)
                assertEquals("$name omitted",parseSegments(f[11]),out.omitted)
                assertEquals("$name flags",f[12],(if(out.allTextCovered)"1"else"0")+(if(out.sourceBoundariesValid)"1"else"0"))
                if(f[12]=="11"){
                    val grouped=StudioClassicFasterRegroup.apply(out,n)
                    assertEquals("$name all stages",f.drop(13).map(::groups),grouped.stages)
                    eligible++
                }else assertEquals(13,f.size)
            }
        }
        assertEquals(54,eligible)
        assertEquals(listOf(32,32,32),counts.values.toList())
    }
    @Test fun actualHistoricalStitcherOffsetsSortAndRepairFlagsWithoutPublishingOrDropping(){
        val cases=rows("fast-historical-stitch.tsv.gz");assertEquals(64,cases.size)
        var repairs=0;var dropped=0
        for((i,row) in cases.withIndex()){
            val f=row.split('\t');val samples=f[0].toLong()
            val scenes=f[1].split(';').map{piece->
                val (a,b)=piece.split(':',limit=2);val h=a.split(',').map(String::toLong)
                val slice=StudioClassicFastPlan.Slice(h[0].toInt(),h[1]/1000.0,h[2]/1000.0,h[3],h[4])
                val cues=b.split('/').map{c->
                    val v=c.split(',');StudioClassicFastTiming.LocalCue(v[0].toInt(),v[1].toLong(),v[2].toLong(),
                        String(Base64.getDecoder().decode(v[3]),Charsets.UTF_8))
                }
                StudioClassicFastTiming.LocalScene(slice,cues,h[5]==1L,h[6]==1L)
            }
            val expected=f[2].split(';').map{it.split(',').map(String::toLong)}
            val result=StudioClassicFastTiming.stitchIndependent(scenes,samples)
            assertEquals("case $i all raw row identities retained",scenes.sumOf{it.cues.size},result.rows.size)
            val actual=result.rows.map{r->
                assertEquals(scenes.single{it.slice.index==r.sceneIndex}.cues[r.cue.index],r.cue)
                if(r.repairedEnd)repairs++
                if(!r.wouldCompose)dropped++
                listOf(r.sceneIndex.toLong(),r.cue.index.toLong(),r.startMillis,r.endMillis,
                    if(r.repairedEnd)1L else 0L,if(r.wouldCompose)1L else 0L,if(r.inSourceBounds)1L else 0L)
            }
            assertEquals("case $i actual upstream stitch timestamps/order/eligibility",expected,actual)
            assertEquals(f[3]=="1",result.priorGeometryValid)
            assertFalse(result.subtitleExportAllowed)
        }
        assertEquals(51,repairs);assertEquals(24,dropped)
    }
}
