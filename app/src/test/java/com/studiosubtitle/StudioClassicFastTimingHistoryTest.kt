package com.studiosubtitle

import java.io.File
import java.nio.file.Files
import java.util.Base64
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StudioClassicFastTimingHistoryTest {
    private val projectId="ab".repeat(32)
    private fun prepared(s:StudioClassicFastPlan.Sensitivity)=StudioClassicFastPlan.prepareWith(64000,{at,n->FloatArray(n){((at+it)%512)/512f}},s,
        detect={_,_,_->listOf(
            StudioSemanticScenes.Scene(0.0,1.5,1.5,0.0,.05),
            StudioSemanticScenes.Scene(1.5,2.5,1.0,.05,.05),
            StudioSemanticScenes.Scene(2.5,4.0,1.5,.049,.05))},
        scan={slice,_,push->push(0L,FloatArray((slice.sampleCount/512+1).toInt()){if(slice.index==1)0f else 1f})})
    private fun raw(p:StudioClassicFastPlan.Prepared, deferred:Boolean=false, overhang:Boolean=false)=
        StudioClassicFastPlan.runSensitivityQa(p){profile,scene,windows->
            val id=10+scene.slice.index
            val text=if(id==10)"庭" else "空"
            val rawIds=if(deferred&&id==12)listOf(50364,id,50389,50389,21) else listOf(50364,id,50389)
            val pending=if(deferred&&id==12)listOf(21) else emptyList()
            val segment=StudioClassicFasterWordTiming.RawSegment(listOf(50364,id,50389),0.0,.5)
            val input=StudioClassicFasterWordTiming.Input(0,200,listOf(segment),listOf(id),listOf(.9f),emptyList())
            val row=StudioClassicFasterPacket.Row(windows.single().geometry,rawIds,0f,0f,0f,input,pending)
            val word=StudioClassicFasterWordTiming.Word(listOf(id),text,.10,if(overhang&&id==12)2.0 else .50,.9)
            val bytes=text.toByteArray()+if(pending.isNotEmpty())byteArrayOf(0xe3.toByte())else byteArrayOf()
            StudioClassicFasterNative.SensitivityRawQa(profile,StudioClassicFasterNative.RawQa(
                StudioClassicFasterPacket.Batch(listOf(row)),listOf(StudioClassicFasterWordTiming.Segment(segment,listOf(word),word.start,word.end)),
                listOf(StudioClassicFasterNative.RawHypothesis(bytes,if(pending.isEmpty())text else null))))
        }
    @Test fun everySceneRestoresIndependentSourceAndUsesActualProfileThreshold(){
        for(s in StudioClassicFastPlan.Sensitivity.entries){
            val p=prepared(s);val raw=raw(p);val calls=mutableListOf<Int>()
            val result=StudioClassicFastTiming.finishIndependent(p,raw,{slice,read->
                calls+=slice.index
                assertArrayEquals(FloatArray(32){((slice.startSample+it)%512)/512f},read(0,32),0f)
                FloatArray(((slice.sampleCount+511)/512).toInt()){if(it in 5..15).2f else .9f}
            })
            assertEquals(listOf(0,2),calls)
            assertEquals(s,result.sensitivity)
            assertEquals(listOf(0,1,2),result.scenes.map{it.slice.index})
            for(i in listOf(0,2)){
                val d=result.scenes[i].diagnostic
                assertEquals(StudioClassicFasterQa.Gate.MISSING_JAPANESE_MERGE_PHASES,d.gate)
                val local=d.sourceTimeline!!.adjusted.single().words.single()
                assertEquals( .10,local.start,0.0)
                assertEquals(if(s==StudioClassicFastPlan.Sensitivity.AGGRESSIVE).50 else .20,local.end,0.0)
                val expectedMask=if(s==StudioClassicFastPlan.Sensitivity.AGGRESSIVE)emptyList()else listOf(StudioClassicFasterStableTimeline.Silence(.16,.512))
                assertEquals(expectedMask,result.scenes[i].silence)
            }
            assertEquals(StudioClassicFasterQa.Gate.NO_SPEECH_PLAN,result.scenes[1].diagnostic.gate)
            assertFalse(result.subtitleExportAllowed)
        }
    }
    @Test fun rawDeferredAndOutOfSceneOverhangAreRetainedWithDistinctGates(){
        val p=prepared(StudioClassicFastPlan.Sensitivity.AGGRESSIVE)
        val r=raw(p,deferred=true);val calls=mutableListOf<Int>()
        val initial=StudioFastQaHistory.capture(projectId,p,r)
        val out=StudioClassicFastTiming.finishIndependent(p,r,{slice,_->calls+=slice.index;FloatArray(((slice.sampleCount+511)/512).toInt()){1f}})
        assertEquals(listOf(0),calls)
        assertEquals(StudioClassicFasterQa.Gate.DEFERRED_RAW_TEXT,out.scenes[2].diagnostic.gate)
        val complete=StudioFastQaHistory.fromResult(projectId,out)
        assertEquals(initial.scenes.map{it.windows},complete.scenes.map{it.windows})
        assertEquals(listOf(21),complete.scenes[2].windows.single().deferredIds)
        assertArrayEquals("空".toByteArray()+byteArrayOf(0xe3.toByte()),Base64.getDecoder().decode(complete.scenes[2].windows.single().utf8Base64))
        assertNull(complete.scenes[2].timelineBounds)
        assertFalse(complete.subtitleExportAllowed)
        val bad=StudioClassicFastTiming.finishIndependent(p,raw(p,overhang=true),{slice,_->FloatArray(((slice.sampleCount+511)/512).toInt()){1f}})
        assertEquals(StudioClassicFasterQa.Gate.UNSAFE_TIMELINE,bad.scenes[2].diagnostic.gate)
        assertEquals(2.0,bad.scenes[2].diagnostic.sourceTimeline!!.restored.single().end,0.0)
        assertFalse(StudioFastQaHistory.fromResult(projectId,bad).scenes[2].timelineBounds!!)
    }
    @Test fun crossProfileOrMissingSceneRejectBeforeSecondDetector(){
        val p=prepared(StudioClassicFastPlan.Sensitivity.CONSERVATIVE)
        val r=raw(p)
        val other=r.toMutableList().also{it[2]=it[2].copy(raw=it[2].raw!!.copy(sensitivity=StudioClassicFasterNative.RawSensitivity.AGGRESSIVE))}
        for(rows in listOf(other,r.dropLast(1),r.reversed())){
            assertThrows(IllegalArgumentException::class.java){
                StudioClassicFastTiming.finishIndependent(p,rows,{_,_->error("Unvalidated input reached model")})
            }
        }
    }
    @Test fun independentHistoryRoundTripsAllScenesAndAtomicCancellationKeepsRaw(){
        val p=prepared(StudioClassicFastPlan.Sensitivity.AGGRESSIVE);val r=raw(p,deferred=true)
        val initial=StudioFastQaHistory.capture(projectId,p,r)
        val final=StudioFastQaHistory.fromResult(projectId,StudioClassicFastTiming.finishIndependent(p,r,{slice,_->FloatArray(((slice.sampleCount+511)/512).toInt()){1f}}))
        val root=Files.createTempDirectory("fast-qa-history").toFile()
        try{
            assertEquals(initial,StudioFastQaHistory.decode(StudioFastQaHistory.encode(initial)))
            assertEquals(final,StudioFastQaHistory.decode(StudioFastQaHistory.encode(final)))
            val gate=StudioFasterQaHistory.CommitGate()
            StudioFastQaHistory.publish(root,initial,gate)
            gate.cancel()
            assertThrows(CancellationException::class.java){StudioFastQaHistory.publish(root,final,gate)}
            assertEquals(initial,StudioFastQaHistory.load(root,projectId))
            StudioFastQaHistory.publish(root,final,StudioFasterQaHistory.CommitGate())
            assertEquals(final,StudioFastQaHistory.load(root,projectId))
            assertEquals(listOf("$projectId.classic-fast-qa"),root.list()!!.toList())
            assertThrows(IllegalArgumentException::class.java){StudioFastQaHistory.decode(StudioFastQaHistory.encode(final)+byteArrayOf(1))}
            assertThrows(IllegalArgumentException::class.java){StudioFastQaHistory.encode(final.copy(scenes=final.scenes.reversed()))}
        }finally{root.deleteRecursively()}
    }
    @Test fun actualJobCheckpointKeepsRawIfSecondModelOrTimelineFails(){
        val p=prepared(StudioClassicFastPlan.Sensitivity.CONSERVATIVE);val r=raw(p)
        val root=Files.createTempDirectory("fast-raw-before-timing").toFile()
        try{
            assertThrows(IllegalStateException::class.java){
                StudioFastQaHistory.checkpointThenFinishIndependent(root,projectId,p,r,StudioFasterQaHistory.CommitGate()){
                    StudioClassicFastTiming.finishIndependent(p,r,{_,_->error("simulated unavailable second detector")})
                }
            }
            val initial=StudioFastQaHistory.capture(projectId,p,r)
            assertEquals(initial,StudioFastQaHistory.load(root,projectId))
            val final=StudioFastQaHistory.checkpointThenFinishIndependent(root,projectId,p,r,StudioFasterQaHistory.CommitGate()){
                StudioClassicFastTiming.finishIndependent(p,r,{slice,_->FloatArray(((slice.sampleCount+511)/512).toInt()){1f}})
            }
            assertEquals(StudioFastQaHistory.fromResult(projectId,final),StudioFastQaHistory.load(root,projectId))
        }finally{root.deleteRecursively()}
    }
    @Test fun historyKeepsPreparedFractionalEofGeometryRatherThanTruncatingOrRejectingIt(){
        val p=StudioClassicFastPlan.prepareWith(64001,{_,n->FloatArray(n){.2f}},StudioClassicFastPlan.Sensitivity.BALANCED,
            detect={_,_,_->listOf(StudioSemanticScenes.Scene(0.0,3.9991,3.9991,0.0,0.0))},
            scan={slice,_,push->push(0L,FloatArray((slice.sampleCount/512+1).toInt()){1f})})
        assertEquals(63984L,p.scenes.single().slice.endSample)
        val r=StudioFastQaHistory.capture(projectId,p,raw(p))
        assertEquals(64001L,r.sourceSamples)
        assertEquals(63984L,StudioFastQaHistory.decode(StudioFastQaHistory.encode(r)).scenes.single().slice.endSample)
    }
    @Test fun historicalOffsetsKeepFractionalRoundedTimestampAndPaddedOverlap(){
        val a=StudioClassicFastPlan.Slice(0,0.0,2.1,0,33600)
        val b=StudioClassicFastPlan.Slice(1,1.001,4.05, (1.001*16000).toLong(),64000)
        val r=StudioClassicFastTiming.stitchIndependent(listOf(
            StudioClassicFastTiming.LocalScene(b,listOf(StudioClassicFastTiming.LocalCue(0,0,1000,"次"),StudioClassicFastTiming.LocalCue(1,1100,1100,"同じ")),true,true),
            StudioClassicFastTiming.LocalScene(a,listOf(StudioClassicFastTiming.LocalCue(0,1500,2100,"先")),true,true)),64000)
        assertEquals(listOf("次","先","同じ"),r.rows.map{it.text})
        assertEquals(listOf(1001L,1500L,2101L),r.rows.map{it.startMillis})
        assertEquals(listOf(2001L,2100L,2201L),r.rows.map{it.endMillis})
        assertEquals(listOf(false,false,true),r.rows.map{it.repairedEnd})
        assertFalse(r.priorGeometryValid)
        assertFalse(r.subtitleExportAllowed)
    }
}
