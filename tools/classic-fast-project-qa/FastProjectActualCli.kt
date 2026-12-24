package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Host-only real cached ARM64 CT2 transport. Uses the exact app job orchestration,
 * speech planning, mandatory SHA/cache lease, FST1 validation/token-byte timing,
 * separate source detector and raw-first FAS1 publication. Only native transport
 * is a Linux subprocess instead of Android JNI. No normal subtitle files.
 */
internal object FastProjectActualCli {
    private fun words(ws:List<StudioClassicFasterWordTiming.Word>)=ws.joinToString(";"){w->
        "${Base64.getEncoder().encodeToString(w.text.toByteArray(Charsets.UTF_8))},${w.ids.joinToString(".")},${w.start},${w.end},${w.confidence}"
    }
    private fun line(tag:String,s:StudioClassicFasterStableTimeline.Segment)=
        "$tag\t${s.start}\t${s.end}\t${s.tokens.joinToString(",")}\t${words(s.words)}"
    private fun writePcm(file:File,p:FloatArray){
        val b=ByteBuffer.allocate(p.size*4).order(ByteOrder.LITTLE_ENDIAN)
        p.forEach(b::putFloat);file.writeBytes(b.array())
    }
    @JvmStatic fun main(args:Array<String>){
        require(args.size==6)
        val source=File(args[0]).absoluteFile;val first=File(args[1]).absoluteFile;val second=File(args[2]).absoluteFile
        val model=File(args[3]).absoluteFile;val native=File(args[4]).absoluteFile;val root=File(args[5]).absoluteFile
        require(source.length() in 4..StudioClassicFasterPlan.maxQaSamples*4&&source.length()%4==0L&&native.canExecute())
        val data=source.readBytes()
        val b=ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        val pcm=FloatArray(b.remaining()/4){b.float}
        fun sha(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b).joinToString(""){"%02x".format(it)}
        val fp="public-neutral-fixture:"+sha(data);val id=sha("$fp:0:AUDIO".toByteArray())
        val identity=StudioClassicFastProjectQa.Identity(id,fp,0,"AUDIO")
        val manifest=mutableListOf<String>()
        for(s in StudioClassicFastPlan.Sensitivity.entries){
            val profile=s.name.lowercase(java.util.Locale.ROOT)
            val scope=File(root,profile).apply{mkdirs()}
            val history=File(scope,"private-history")
            val result=StudioClassicFastProjectQa.runWith(history,identity,source,pcm.size.toLong(),s,
                StudioFasterQaHistory.CommitGate(),{}, {},
                prepare={
                    StudioClassicFastPlan.prepare(pcm.size.toLong(),{at,n->pcm.copyOfRange(at.toInt(),at.toInt()+n)},first,s)
                },decode={p->
                    for(scene in p.scenes){
                        val g=scene.slice
                        val d=File(scope,"scene-${g.index}").apply{mkdirs()}
                        File(d,"spans.tsv").writeText(scene.decoder.windows.flatMap{it.ranges}.joinToString("\n"){v->"${v.start}\t${v.end}"}+
                            if(scene.decoder.windows.isEmpty())"" else "\n")
                    }
                    StudioClassicFastPlan.runSensitivityQa(p){profileWire,scene,windows->
                        val d=File(scope,"scene-${scene.slice.index}")
                        val raw=StudioClassicFasterNative.decodeVerifiedWith(model,windows){path,offsets,audio,cancel->
                            cancel()
                            val files=audio.mapIndexed{i,frame->File(d,"window-$i.f32").also{writePcm(it,frame)}}
                            require(offsets.toList()==windows.map{it.geometry.offsetSamples})
                            val packet=File(d,"packet.fst1")
                            val command=listOf(native.absolutePath,path,profile)+files.map{it.absolutePath}
                            val proc=ProcessBuilder(command).apply{
                                environment()["STUDIO_FASTER_PACKET"]=packet.absolutePath
                                redirectOutput(File(d,"native.jsonl"));redirectError(File(d,"native-stderr.txt"))
                            }.start()
                            if(!proc.waitFor(900,TimeUnit.SECONDS)){proc.destroyForcibly();error("Native Fast scene timed out; no substitute.")}
                            check(proc.exitValue()==0){"Native Fast scene failed: ${File(d,"native-stderr.txt").readText().takeLast(500)}"}
                            cancel();require(packet.length() in 16..StudioClassicFasterPacket.maxBytes.toLong())
                            packet.readBytes()
                        }
                        println("ACTUAL_FST1 $profile scene=${scene.slice.index} windows=${raw.packet.rows.size} ids=${raw.packet.rows.sumOf{it.rawIds.size}} pairs=${raw.packet.rows.sumOf{it.input.path.size}}")
                        StudioClassicFasterNative.SensitivityRawQa(profileWire,raw)
                    }
                },finish={p,raw->StudioClassicFastTiming.finish(p,raw,{second})},
                onCheckpoint={r,final->
                    check(StudioFastQaHistory.load(history,id)==r&&!r.subtitleExportAllowed)
                    if(!final)File(scope,"raw.fas1").writeBytes(StudioFastQaHistory.encode(r))
                    else {
                        val initial=StudioFastQaHistory.decode(File(scope,"raw.fas1").readBytes())
                        check(initial.scenes.map{it.windows}==r.scenes.map{it.windows}&&initial.scenes.map{it.slice}==r.scenes.map{it.slice}&&initial.sensitivity==r.sensitivity)
                    }
                    println("FAS1 $profile final=$final scenes=${r.scenes.size} ids=${r.scenes.sumOf{it.windows.sumOf{w->w.rawIds.size}}} export=${r.subtitleExportAllowed}")
                })
            val final=StudioFastQaHistory.load(history,id)!!
            check(!result.subtitleExportAllowed&&!final.subtitleExportAllowed)
            for(scene in result.scenes){
                val g=scene.slice;val diag=scene.diagnostic;val raw=diag.source.raw
                val d=File(scope,"scene-${g.index}")
                manifest+="$profile\t${g.index}\t${g.startSample}\t${g.endSample}\t${g.asrOffsetSeconds}\t${g.asrEndSeconds}\t${diag.gate}"
                val lines=mutableListOf<String>()
                raw?.compacted?.forEach { seg->lines+=line("I",StudioClassicFasterStableTimeline.Segment(seg.raw.tokens,seg.words,seg.start,seg.end)) }
                scene.silence.forEach{m->lines+="M\t${m.start}\t${m.end}"}
                val t=diag.sourceTimeline
                if(t!=null){
                    for((tag,segments) in listOf("R" to t.restored,"O" to t.ordered,"A" to t.adjusted,"Z" to t.omitted))
                        segments.forEach { lines+=line(tag,it) }
                }
                val group=diag.rawRegroup
                if(group!=null)for((idx,stage) in group.stages.withIndex())for(c in stage)lines+="Q\t$idx\t${words(c.words)}"
                val j=diag.japanesePrefix
                lines+="F\t${diag.gate}\t${t?.allTextCovered}\t${t?.sourceBoundariesValid}\t${group?.complete}\t${group?.sourceBoundariesValid}\t${j?.rawCoverageValid}\t${j?.sourceBoundariesValid}"
                File(d,"diagnostic.tsv").writeText(lines.joinToString("\n")+"\n")
            }
            val stitch=result.historicalOffsetDiagnostic
            File(scope,"offsets.tsv").writeText(stitch.rows.joinToString("\n"){r->
                "${r.sceneIndex}\t${r.cue.index}\t${r.cue.startMillis}\t${r.cue.endMillis}\t${r.startMillis}\t${r.endMillis}\t${r.repairedEnd}\t${r.wouldCompose}\t${r.inSourceBounds}"
            }+if(stitch.rows.isEmpty())"" else "\n")
            File(scope,"offset-flag.txt").writeText(stitch.priorGeometryValid.toString())
        }
        File(root,"scenes.tsv").writeText(manifest.joinToString("\n")+"\n")
        println("ACTUAL_FAST_PROJECT_HOST_COMPLETE profiles=3 full-scene-raw-history export=false")
    }
}
