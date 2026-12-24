package com.studiosubtitle

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StudioClassicFastProjectQaTest {
    private val fingerprint="fixture://selected|64000|1|qa"
    private fun id(f:String=fingerprint,track:Int=2,mode:String="VIDEO") =
        MessageDigest.getInstance("SHA-256").digest("$f:$track:$mode".toByteArray(Charsets.UTF_8)).joinToString(""){"%02x".format(it)}
    private val project=StudioClassicFastProjectQa.Identity(id(),fingerprint,2,"VIDEO")
    private val s=StudioClassicFastPlan.Sensitivity.AGGRESSIVE
    private fun prepared()=StudioClassicFastPlan.prepareWith(32000,{_,n->FloatArray(n){.2f}},s,
        detect={_,_,_->listOf(StudioSemanticScenes.Scene(0.0,2.0,2.0,0.0,0.0))},
        scan={slice,_,push->push(0L,FloatArray((slice.sampleCount/512+1).toInt()){1f})})
    private fun raw(p:StudioClassicFastPlan.Prepared)=StudioClassicFastPlan.runSensitivityQa(p){profile,_,windows->
        val seg=StudioClassicFasterWordTiming.RawSegment(listOf(50364,10,50389),0.0,.5)
        val inp=StudioClassicFasterWordTiming.Input(0,200,listOf(seg),listOf(10),listOf(.9f),emptyList())
        val row=StudioClassicFasterPacket.Row(windows.single().geometry,seg.tokens,0f,0f,0f,inp,emptyList())
        val word=StudioClassicFasterWordTiming.Word(listOf(10),"庭",.1,.5,.9)
        StudioClassicFasterNative.SensitivityRawQa(profile,StudioClassicFasterNative.RawQa(StudioClassicFasterPacket.Batch(listOf(row)),
            listOf(StudioClassicFasterWordTiming.Segment(seg,listOf(word),word.start,word.end)),
            listOf(StudioClassicFasterNative.RawHypothesis("庭".toByteArray(),"庭"))))
    }
    private fun finish(p:StudioClassicFastPlan.Prepared,r:List<StudioClassicFastPlan.RawScene<StudioClassicFasterNative.SensitivityRawQa>>) =
        StudioClassicFastTiming.finishIndependent(p,r,{slice,_->FloatArray(((slice.sampleCount+511)/512).toInt()){1f}})
    private inline fun workspace(block:(File,File)->Unit){
        val root=Files.createTempDirectory("fast-selected-project").toFile()
        try{val f=File(root,"cached-audio.wav").apply{writeBytes(ByteArray(128000){it.toByte()})};block(root,f)}
        finally{root.deleteRecursively()}
    }
    @Test fun validatesProjectFingerprintTrackModeBeforePlanOrNative(){
        workspace{root,source->
            for(bad in listOf(project.copy(projectId="0".repeat(64)),project.copy(track=3),project.copy(mode="EXTRACT"),project.copy(fingerprint="new"))){
                assertThrows(IllegalArgumentException::class.java){
                    StudioClassicFastProjectQa.runWith(root,bad,source,32000,s,StudioFasterQaHistory.CommitGate(),{}, {},
                        prepare={error("invalid project planned")},decode={error("invalid project decoded")},finish={_,_->error("invalid project timed")})
                }
            }
            assertNull(StudioFastQaHistory.load(root,project.projectId))
        }
    }
    @Test fun selectedProjectRawCheckpointBeforeTimingAndCuesNeverTouched(){
        workspace{root,source->
            val cues=File(root,"existing.cues").apply{writeText("keep cues")}
            val faster=File(root,"existing.faster-qa").apply{writeText("keep Faster history")}
            val observed=mutableListOf<Boolean>()
            val d=StudioClassicFastProjectQa.runWith(root,project,source,32000,s,StudioFasterQaHistory.CommitGate(),{}, {},
                prepare=::prepared,decode=::raw,finish={p,r->
                    assertEquals(StudioFastQaHistory.Phase.RAW_CAPTURED,StudioFastQaHistory.load(root,project.projectId)!!.scenes.single().phase)
                    finish(p,r)
                },onCheckpoint={r,final->
                    assertEquals(project.projectId,r.projectId);assertEquals(s,r.sensitivity);observed+=final
                    assertEquals(r,StudioFastQaHistory.load(root,project.projectId))
                })
            assertEquals(listOf(false,true),observed)
            assertEquals(StudioClassicFasterQa.Gate.MISSING_JAPANESE_MERGE_PHASES,d.scenes.single().diagnostic.gate)
            assertFalse(d.subtitleExportAllowed);assertEquals("keep cues",cues.readText());assertEquals("keep Faster history",faster.readText())
        }
    }
    @Test fun sameSizeAndMtimeAudioReplacementCannotPublishEvenRaw(){
        workspace{root,source->
            val stamp=source.lastModified()
            assertThrows(IllegalStateException::class.java){
                StudioClassicFastProjectQa.runWith(root,project,source,32000,s,StudioFasterQaHistory.CommitGate(),{}, {},
                    prepare=::prepared,decode={p->
                        source.writeBytes(ByteArray(128000){5});assertTrue(source.setLastModified(stamp));raw(p)
                    },finish={_,_->error("changed source timed")})
            }
            assertNull(StudioFastQaHistory.load(root,project.projectId))
        }
    }
    @Test fun selectionChangeOrCancellationDuringTimingKeepsOnlyRaw(){
        for(cancel in listOf(false,true))workspace{root,source->
            var valid=true
            val gate=StudioFasterQaHistory.CommitGate()
            val checkProject={check(valid){"project changed"}}
            val expected=if(cancel)CancellationException::class.java else IllegalStateException::class.java
            assertThrows(expected){
                StudioClassicFastProjectQa.runWith(root,project,source,32000,s,gate,checkProject,{},
                    prepare=::prepared,decode=::raw,finish={p,r->
                        if(cancel)gate.cancel()else valid=false
                        finish(p,r)
                    })
            }
            val h=StudioFastQaHistory.load(root,project.projectId)!!
            assertEquals(StudioFastQaHistory.Phase.RAW_CAPTURED,h.scenes.single().phase)
            assertFalse(h.subtitleExportAllowed);assertTrue(root.list()!!.none{it.endsWith(".fast-partial")})
        }
    }
    @Test fun planDoesNotSubstituteProfileOrGeometry(){
        workspace{root,source->
            assertThrows(IllegalArgumentException::class.java){
                StudioClassicFastProjectQa.runWith(root,project,source,32001,s,StudioFasterQaHistory.CommitGate(),{}, {},
                    prepare=::prepared,decode={error("mismatched plan decoded")},finish={_,_->error("mismatched plan timed")})
            }
            assertNull(StudioFastQaHistory.load(root,project.projectId))
        }
    }
}
