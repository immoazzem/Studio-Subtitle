package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files

/** Host-only QA. Actual Fast Semantic, initial VAD and pinned second native ORT
 * on neutral licensed speech. In-memory raw token/word rows are synthetic to
 * test the routing/checkpoint without another multi-GB ASR transfer.
 */
internal object FastTimingRealCli {
    @JvmStatic fun main(args:Array<String>){
        val source=File(args[0]);val first=File(args[1]);val second=File(args[2])
        require(source.length() in 4..StudioClassicFasterPlan.maxQaSamples*4&&source.length()%4==0L)
        val b=ByteBuffer.wrap(source.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val pcm=FloatArray(b.remaining()/4){b.float}
        for(s in StudioClassicFastPlan.Sensitivity.entries){
            val p=StudioClassicFastPlan.prepare(pcm.size.toLong(),{at,n->pcm.copyOfRange(at.toInt(),at.toInt()+n)},first,s)
            // Deliberately synthetic committed text on each real decoder window.
            val raw=StudioClassicFastPlan.runSensitivityQa(p){profile,scene,windows->
                val rows=windows.mapIndexed{i,w->
                    val id=10+scene.slice.index*8+i
                    val offset=w.geometry.offsetSamples/16000.0
                    val end=offset+.5
                    require(w.geometry.sampleCount>=8000)
                    val seg=StudioClassicFasterWordTiming.RawSegment(listOf(50364,id,50389),offset,end)
                    val input=StudioClassicFasterWordTiming.Input(0,100,listOf(seg),listOf(id),listOf(.9f),emptyList())
                    StudioClassicFasterPacket.Row(w.geometry,seg.tokens,0f,0f,0f,input,emptyList())
                }
                val words=rows.map{r->
                    val seg=r.input.segments.single()
                    StudioClassicFasterWordTiming.Segment(seg,listOf(StudioClassicFasterWordTiming.Word(r.input.text,"語",seg.start+.1,seg.end,.9)),
                        seg.start+.1,seg.end)
                }
                StudioClassicFasterNative.SensitivityRawQa(profile,StudioClassicFasterNative.RawQa(StudioClassicFasterPacket.Batch(rows),words,
                    rows.map{StudioClassicFasterNative.RawHypothesis("語".toByteArray(),"語")}))
            }
            val root=Files.createTempDirectory("fast-timing-neutral").toFile()
            try{
                val id="ab".repeat(32)
                val output=StudioFastQaHistory.checkpointThenFinish(root,id,p,raw,{second},StudioFasterQaHistory.CommitGate())
                val history=StudioFastQaHistory.load(root,id)
                check(history==StudioFastQaHistory.fromResult(id,output)&&!history!!.subtitleExportAllowed&&!output.subtitleExportAllowed)
                for(scene in output.scenes){
                    val d=scene.diagnostic;val slice=scene.slice
                    val masks=scene.silence.joinToString(";"){m->"${m.start},${m.end}"}
                    println("${s.name}\t${slice.index}\t${slice.startSample}\t${slice.endSample}\t${d.gate}\t$masks")
                }
                println("F\t${s.name}\t${p.scenes.size}\t${p.windowCount}\t${history.scenes.size}\t${output.subtitleExportAllowed}")
            }finally{root.deleteRecursively()}
        }
    }
}
