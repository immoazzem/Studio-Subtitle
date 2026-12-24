package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import java.util.zip.GZIPInputStream
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StudioClassicFidelityPlanTest {
    private fun pcm(at:Long,n:Int)=FloatArray(n){i->(((at+i)%4096)-2048)/4096f}
    private fun crc(p:FloatArray):String=CRC32().apply{
        val b=ByteBuffer.allocate(p.size*4).order(ByteOrder.LITTLE_ENDIAN);p.forEach(b::putFloat);update(b.array())
    }.value.toString(16).padStart(8,'0')
    private fun data()=GZIPInputStream(requireNotNull(javaClass.getResourceAsStream("/fidelity-firered-oracle.tsv.gz"))).
        bufferedReader().use{it.readLines().filterNot{r->r.startsWith("#")}}
    @Test fun pinnedDesktopProfilesSpecifyDistinctOpenAiModelAndFireRedFrameRules(){
        val rows=data().filter{it.startsWith("P\t")}
        assertEquals(3,rows.size)
        for(row in rows){
            val f=row.split('\t');val s=StudioClassicFidelityPlan.Sensitivity.valueOf(f[1]);val p=StudioClassicFidelityPlan.profile(s)
            assertEquals(f[2].toDouble(),p.sceneMinSeconds,0.0);assertEquals(f[3].toDouble(),p.sceneMaxSeconds,0.0)
            assertEquals(f[4].toDouble(),p.threshold,0.0);assertEquals(f[5].toInt(),p.smoothWindow)
            assertEquals(f[6].toInt(),p.minSpeechFrames);assertEquals(f[7].toInt(),p.minSilenceFrames);assertEquals(f[8].toInt(),p.maxSpeechFrames)
            assertEquals(f[9].toInt(),p.startPadMs);assertEquals(f[10].toInt(),p.endPadMs)
            assertEquals(f[11].toDouble(),p.gapSeconds,0.0);assertEquals(f[12].toDouble(),p.maxGroupSeconds,0.0)
            assertEquals(f[13],p.modelName);assertEquals(f[14],p.engine);assertEquals(f[15],p.segmenter)
            assertEquals(f[16].toInt(),p.beamSize);assertEquals(f[17].toInt(),p.bestOf);assertEquals(f[18].toDouble(),p.patience,0.0)
            assertEquals(f[19].toDouble(),p.compressionRatioThreshold,0.0);assertEquals(f[20].toDouble(),p.logprobThreshold,0.0)
            assertEquals(f[21].toDouble(),p.noSpeechThreshold,0.0);assertEquals(f[22].toDouble(),p.logprobMargin,0.0)
            assertEquals(f[23]=="1",p.previousText);assertEquals(f[24]=="1",p.wordTimestamps);assertEquals(f[25]=="1",p.fp16Requested)
            assertEquals(f[26]=="1",p.postModelFilter)
            assertEquals(listOf(0.0),p.temperature);assertEquals("ja",p.language);assertEquals("transcribe",p.task)
            assertEquals(0.0,p.maxInitialTimestamp,0.0);assertFalse(p.dropNonverbal);assertEquals(0.0,p.minGroupSeconds,0.0)
            assertFalse(p.useGpuVad);assertFalse(p.asrImplemented)
        }
        assertEquals(StudioClassicFidelityPlan.Sensitivity.AGGRESSIVE,StudioClassicFidelityPlan.defaultSensitivity)
    }
    private fun unpack(s:String):FloatArray=s.split(';').flatMap{run->
        val (count,value)=run.split(':');List(count.toInt()){value.toFloat()}
    }.toFloatArray()
    @Test fun exactOfficialFireRedDecisionPaddingGroupingAndWhisperProContiguousAudio(){
        val cases=data().filter{it.startsWith("C\t")}
        assertEquals(120,cases.size)
        var groups=0;var segments=0
        for(row in cases){
            val f=row.split('\t');val name=f[1];val s=StudioClassicFidelityPlan.Sensitivity.valueOf(f[2])
            val n=f[3].toLong();val probs=unpack(f[4])
            val result=StudioClassicFidelityPlan.fromProbabilities(n,probs,s)
            assertEquals("$name frame decisions",f[5],result.decisions.joinToString(""){if(it)"1"else"0"})
            val raw=if(f[6]=="-")emptyList()else f[6].split(';').map{v->
                val (a,b)=v.split(',').map(String::toDouble);StudioClassicFidelityPlan.RawTimestamp(a,b)
            }
            assertEquals("$name timestamp geometry",raw,result.raw)
            val want=if(f[7]=="-")emptyList()else f[7].split(';')
            assertEquals("$name padded count",want.size,result.segments.size)
            for((idx,seg) in result.segments.withIndex()){
                segments++;val a=want[idx].split(',')
                assertEquals("$name padding start",a[0].toDouble(),seg.startSeconds,0.0)
                assertEquals("$name padding end",a[1].toDouble(),seg.endSeconds,0.0)
                assertEquals(a[2].toLong(),seg.startSample);assertEquals(a[3].toLong(),seg.endSample)
                assertEquals(a[4].toDouble(),seg.raw.startSeconds,0.0);assertEquals(a[5].toDouble(),seg.raw.endSeconds,0.0)
                assertEquals("$name confidence",a[6].toDouble(),seg.confidence.toDouble(),2e-7)
            }
            val expected=if(f[8]=="-")emptyList()else f[8].split(';')
            assertEquals("$name group count",expected.size,result.groups.size)
            for((idx,g) in result.groups.withIndex()){
                groups++;val a=expected[idx].split(',')
                assertEquals(a[0],g.segments.joinToString("."){result.segments.indexOf(it).toString()})
                assertEquals(a[1].toDouble(),g.asrOffsetSeconds,0.0);assertEquals(a[2].toDouble(),g.asrEndSeconds,0.0)
                assertEquals(a[3].toLong(),g.startSample);assertEquals(a[4].toLong(),g.endSample)
                assertEquals("$name complete contiguous group PCM",a[5],crc(g.materialize(::pcm)))
                assertEquals(g.sampleCount/160,g.contentMelFrames)
                assertEquals(g.contentMelFrames+3000,g.paddedMelFrames)
                assertEquals(3000,g.encoderMelFrames)
            }
            assertFalse(result.asrReady);assertFalse(result.subtitleExportAllowed)
        }
        assertTrue(groups>40&&segments>60)
    }
    @Test fun scenePlanUsesFrozenPaddedSourceAndRetainsWholeGroupIncludingSilence(){
        val source=64000L;val s=StudioClassicFidelityPlan.Sensitivity.BALANCED
        val scenes=listOf(StudioSemanticScenes.Scene(0.0,2.001,2.001,0.0,.15),
            StudioSemanticScenes.Scene(2.001,4.0,1.999,.1,.05))
        val planned=StudioClassicFidelityPlan.prepareWith(source,::pcm,s,
            detect={n,read,p->
                assertEquals(source,n);assertEquals(28.0,p.sceneMinSeconds,0.0);assertEquals(240.0,p.sceneMaxSeconds,0.0)
                assertArrayEquals(pcm(0,20),read(0,20),0f);scenes
            },probabilities={slice,read->
                assertArrayEquals(pcm(slice.startSample,12),read(0,12),0f)
                FloatArray(StudioClassicFidelityPlan.frameCount(slice.sampleCount)){i->if(i in 20..70||i in 130..180)1f else 0f}
            })
        assertEquals(listOf(0,1),planned.scenes.map{it.slice.index})
        assertEquals(1.901,planned.scenes[1].slice.asrOffsetSeconds,0.0)
        for(scene in planned.scenes){
            val g=scene.vad.groups.single()
            assertTrue(g.segments.size==2)
            assertTrue(g.sampleCount>g.segments.sumOf{it.endSample-it.startSample})
            assertArrayEquals(pcm(scene.slice.startSample+g.startSample,g.sampleCount.toInt()),planned.materialize(scene.slice.index,g),0f)
        }
        assertFalse(planned.subtitleExportAllowed)
    }
    @Test fun unusableFramesInvalidProbabilitiesAndCancellationFailClosed(){
        val s=StudioClassicFidelityPlan.Sensitivity.AGGRESSIVE
        assertEquals(0,StudioClassicFidelityPlan.frameCount(399))
        assertEquals(1,StudioClassicFidelityPlan.frameCount(400))
        assertEquals(2,StudioClassicFidelityPlan.frameCount(560))
        assertThrows(IllegalArgumentException::class.java){StudioClassicFidelityPlan.fromProbabilities(400,floatArrayOf(.1f),s)}
        assertThrows(IllegalArgumentException::class.java){StudioClassicFidelityPlan.fromProbabilities(560,floatArrayOf(Float.NaN,.2f),s)}
        assertThrows(IllegalArgumentException::class.java){StudioClassicFidelityPlan.fromProbabilities(560,floatArrayOf(.1f,.2f,.3f),s)}
        assertThrows(CancellationException::class.java){StudioClassicFidelityPlan.fromProbabilities(560,floatArrayOf(.1f,.2f),s){throw CancellationException("stop")}}
    }
}
