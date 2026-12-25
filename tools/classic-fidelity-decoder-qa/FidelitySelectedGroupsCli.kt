package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.CRC32
import kotlin.math.abs

/** Reads expected data only after native inference has finished. */
internal object FidelitySelectedGroupsCli {
    private fun floats(b:ByteArray):FloatArray = ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { src->
        FloatArray(src.remaining()).also(src::get)
    }
    private fun crc(audio:FloatArray):String {
        val c=CRC32()
        for(x in audio){val b=x.toRawBits();c.update(b);c.update(b ushr 8);c.update(b ushr 16);c.update(b ushr 24)}
        return "%08x".format(c.value)
    }
    private fun text(x:String)=if(x=="-") "" else Base64.getDecoder().decode(x).toString(Charsets.UTF_8)
    private fun ids(x:String)=if(x=="-") emptyList() else x.split(',').map(String::toInt)
    @JvmStatic fun main(args:Array<String>) {
        val graphDir=File(args[0]);val fb=File(args[1]); val expectedFile=File(args[2])
        val results=linkedMapOf<String,StudioFidelitySelectedGroups.Result>()
        val lanes=when(File(graphDir,"align-cpu.txt").readText().trim()){
            "aarch64 DEFAULT"->4;"aarch64 SVE256","x86_64 AVX2"->8;"x86_64 AVX512"->16
            else->error("Unknown attention CPU lanes; no comparison.")
        }
        StudioFidelityTinyDecoder.use(File(graphDir,"encoder.onnx"),File(graphDir,"decoder.onnx")){m->
            StudioFidelityTinyAligner.use(File(graphDir,"alignment.onnx"),File(graphDir,"multilingual.tiktoken")){a->
                val names=mutableListOf("neutral-9s","neutral-long-silence","neutral-multiscene-104s")
                if(System.getenv("STUDIO_FIDELITY_HELDOUT")=="1") names.add("neutral-heldout-94s")
                for(name in names) {
                    val pcm=floats(File(fb,"real/$name/source.f32").readBytes())
                    results[name]=StudioFidelitySelectedGroups.run(pcm,File(fb,"model/cmvn.ark"),
                        File(fb,"real/firered-offline.onnx"),m,a,lanes)
                    if(name=="neutral-multiscene-104s"){val p=results.getValue(name).prepared
                        FidelityMultiSceneProbe.run(File(expectedFile.parentFile,"multiscene-probe"),p.materialize(2,p.scenes[2].vad.groups.first()),m)}
                }
            }
        }
        val ref=expectedFile.readLines().map { it.split('\t') }
        var pos=0
        fun row(tag:String)=ref[pos++].also{check(it[0]==tag){"Reference[$pos]: expected $tag, found "+it[0]}}
        for((name,candidate) in results){
            val p=candidate.prepared;val out=candidate.timeline
            check(!out.exportEnabled && !p.subtitleExportAllowed && !p.asrReady)
            check(row("CASE")[1]==name)
            var nw=0;var tokenCount=0;var raw=0;var expectedGroups=0;var lp=0;var nv=0;var windows=0
            var maxLP=0.0;var maxP=0.0;var lastMs=0L
            val diagnostics=out.raw.iterator()
            for((si,scene) in p.scenes.withIndex()) {
                val sr=row("SCENE")
                check(sr[1].toInt()==si && sr[2].toDouble()==scene.slice.asrOffsetSeconds &&
                    sr[3].toDouble()==scene.slice.asrEndSeconds && sr[4].toLong()==scene.slice.startSample &&
                    sr[5].toLong()==scene.slice.endSample){"$name: scene $si differs"}
                check(out.scenes[si].publishedStart==scene.slice.asrOffsetSeconds)
                for((gi,g) in scene.vad.groups.withIndex()){
                    val r=row("GROUP");val d=diagnostics.next();expectedGroups++
                    check(d.scene==si && r[1].toDouble()==d.start && r[2].toDouble()==d.end &&
                        r[3].toLong()==g.startSample && r[4].toLong()==g.endSample &&
                        crc(p.materialize(si,g))==r[5]){"$name: selected PCM/group differs at $si/$gi"}
                    windows+=d.raw.windowCount
                    for(seg in d.raw.segments) {
                        val s=seg.result;val v=row("RAW");val where="$name scene $si group $gi raw "+s.id
                        check(s.id==v[1].toInt() && s.seek==v[2].toInt() && s.start==v[3].toDouble() &&
                            s.end==v[4].toDouble() && s.text==text(v[6]) && s.tokens==ids(v[7]) &&
                            s.words.size==v[8].toInt()){"$where: raw differs (id ${s.id}/${v[1]}, seek ${s.seek}/${v[2]}, start ${s.start}/${v[3]}, end ${s.end}/${v[4]}, token IDs equal=${s.tokens==ids(v[7])}, word counts ${s.words.size}/${v[8]})"}
                        val diff=abs(seg.avgLogprob-v[5].toDouble());check(diff<=0.0001){"$where: avgLogprob delta $diff"};maxLP=maxOf(maxLP,diff)
                        raw++;tokenCount+=s.tokens.size
                        for(word in s.words){val wr=row("WORD")
                            check(word.start==wr[1].toDouble() && word.end==wr[2].toDouble() && word.text==text(wr[4])){"$where: raw word differs (start ${word.start}/${wr[1]}, end ${word.end}/${wr[2]}, text equal=${word.text==text(wr[4])})"}
                            val pd=abs(word.prob-wr[3].toDouble());check(pd<=0.0001){"$where: word confidence delta $pd"};maxP=maxOf(maxP,pd);nw++
                        }
                    }
                    row("ENDGROUP")
                }
                for(kept in out.scenes[si].rows){val r=row("KEEP");check(kept.start==r[1].toDouble() &&
                    kept.end==r[2].toDouble() && abs(kept.avg-r[3].toDouble())<=0.0001 && kept.text==text(r[4])){"$name: filtered row differs"}}
                val counts=row("FILTERS");lp+=counts[1].toInt();nv+=counts[2].toInt()
            }
            check(!diagnostics.hasNext() && lp==out.logprobRejected && nv==out.nonverbalRejected)
            for(cue in out.cues){val r=row("CUE");check(cue.startMs==r[1].toLong() && cue.endMs==r[2].toLong() &&
                cue.text==text(r[3])){"$name: stitched original-clock cue differs"};lastMs=cue.endMs}
            row("END")
            check(expectedGroups>0 && raw>0 && nw>0 && out.cues.isNotEmpty())
            if(name=="neutral-multiscene-104s") {
                val starts=p.scenes.map{it.slice.asrOffsetSeconds}
                val groups=p.scenes.map{it.vad.groups.size};val kept=out.scenes.map{it.rows.size}
                check(starts==listOf(0.0,36.064,67.554)) { "Unexpected source starts: $starts" }
                check(groups[0]>0&&groups[1]==0&&groups[2]>0&&kept[0]>0&&kept[1]==0&&kept[2]>0)
                check(out.cues.any{it.endMs<=36510} && out.cues.any{it.startMs>=67554})
                check(out.cues.all{it.endMs<=36510 || it.startMs>=67554})
                println("VERIFIED_MULTISCENE sourceSamples=1664000 starts=$starts groups=$groups kept=$kept sourceCuesMs=${out.cues.map{it.startMs to it.endMs}}")
            } else if(name=="neutral-heldout-94s"){
                val starts=p.scenes.map{it.slice.asrOffsetSeconds}
                val groups=p.scenes.map{it.vad.groups.size};val kept=out.scenes.map{it.rows.size}
                check(starts==listOf(0.0,53.504) && groups.all{it>0} && kept.all{it>0})
                check(out.cues.any{it.endMs<=53664} && out.cues.any{it.startMs>=53664})
                println("VERIFIED_HELDOUT sourceSamples=1512000 starts=$starts groups=$groups kept=$kept sourceCuesMs=${out.cues.map{it.startMs to it.endMs}}")
            } else check(p.scenes.size==1 && expectedGroups==(if(name=="neutral-9s")2 else 8))
            if(name=="neutral-long-silence")check(out.cues.any{it.startMs>=45_000})
            println("VERIFIED_SELECTED_GROUPS case=$name scenes=${p.scenes.size} groups=$expectedGroups windows=$windows raw=$raw committedIds=$tokenCount words=$nw cues=${out.cues.size} lastCueMs=$lastMs logprobRejected=$lp nonverbalRejected=$nv maxScoreDelta=$maxLP maxWordPDelta=$maxP export=false")
        }
        check(pos==ref.size)
    }
}
