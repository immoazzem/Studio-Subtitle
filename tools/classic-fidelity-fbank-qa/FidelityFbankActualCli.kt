package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import kotlin.math.abs

/**
 * Hosted actual native FireRed ONNX candidate + Kotlin Fidelity group path.
 * Actual native Kaldi and official CMVN tensors from original scene PCM;
 * independent Python wheel/PyTorch reference. No ASR or subtitles.
 */
internal object FidelityFbankActualCli {
    private fun floats(file:File):FloatArray{
        require(file.length()%4==0L&&file.length() in 4..(8L*1024*1024))
        val b=ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray(b.remaining()/4){b.float}
    }
    private fun crc(p:FloatArray):String=CRC32().apply{
        val b=ByteBuffer.allocate(p.size*4).order(ByteOrder.LITTLE_ENDIAN);p.forEach(b::putFloat);update(b.array())
    }.value.toString(16).padStart(8,'0')
    private fun verify(d:File,s:StudioClassicFidelityPlan.Sensitivity,plan:StudioClassicFidelityPlan.VadPlan,
                       materialize:(StudioClassicFidelityPlan.Group)->FloatArray):Pair<Int,Int>{
        val f=File(d,"${s.name}.tsv").readText().trimEnd('\n').split('\t')
        check(f.size==9&&f[2]==s.name&&f[3].toLong()==plan.sourceSamples)
        check(f[5]==plan.decisions.joinToString(""){if(it)"1"else"0"}){"FireRed actual frame decisions differ: ${d.name} $s"}
        val raw=if(f[6]=="-")emptyList()else f[6].split(';').map{r->
            val (a,b)=r.split(',').map(String::toDouble);StudioClassicFidelityPlan.RawTimestamp(a,b)
        }
        check(raw==plan.raw)
        val seg=if(f[7]=="-")emptyList()else f[7].split(';')
        check(seg.size==plan.segments.size)
        for((i,r) in plan.segments.withIndex()){
            val a=seg[i].split(',')
            check(a[0].toDouble()==r.startSeconds&&a[1].toDouble()==r.endSeconds&&a[2].toLong()==r.startSample&&
                a[3].toLong()==r.endSample&&a[4].toDouble()==r.raw.startSeconds&&a[5].toDouble()==r.raw.endSeconds)
            check(abs(a[6].toDouble()-r.confidence)<=2e-5){"FireRed reference confidence differs"}
        }
        val groups=if(f[8]=="-")emptyList()else f[8].split(';')
        check(groups.size==plan.groups.size)
        for((i,g) in plan.groups.withIndex()){
            val a=groups[i].split(',')
            check(a[0]==g.segments.joinToString("."){plan.segments.indexOf(it).toString()}&&
                a[1].toDouble()==g.asrOffsetSeconds&&a[2].toDouble()==g.asrEndSeconds&&
                a[3].toLong()==g.startSample&&a[4].toLong()==g.endSample)
            check(a[5]==crc(materialize(g))){"WhisperPro contiguous group PCM differs"}
        }
        check(!plan.asrReady&&!plan.subtitleExportAllowed)
        return plan.segments.size to plan.groups.size
    }
    @JvmStatic fun main(args:Array<String>){
        require(args.size==4)
        val root=File(args[0]);val graph=File(args[1]);val sha=args[2];val cmvn=File(args[3]);check(sha==StudioFidelityFireRedFeatures.GRAPH_SHA){"Official FireRed graph reproducibility differs"}
        var maxDelta=0.0;var totalFrames=0;var groupCount=0;var segmentCount=0;var cases=0
        fun infer(dir:File,pcm:FloatArray):FloatArray{
            val detected=StudioFidelityFireRedFeatures.detectScene(pcm,cmvn,graph)
            val extracted=detected.extraction
            val frames=extracted.frames
            val expected=floats(File(dir,"probs.f32"))
            check(extracted.pcm.contentEquals(FidelityFbankFeaturesCli.shorts(File(dir,"pcm.i16"))))
            FidelityFbankFeaturesCli.compare(extracted.rawFbank,floats(File(dir,"raw.f32")),"${dir.name} official raw",1e-4)
            FidelityFbankFeaturesCli.compare(extracted.features,floats(File(dir,"features.f32")),"${dir.name} official normalized",3e-5)
            check(expected.size==frames)
            val got=detected.probabilities
            val delta=got.indices.maxOf{abs(got[it].toDouble()-expected[it])}
            check(delta<=1e-5){"Official DFSMN native ORT probability difference $delta"}
            maxDelta=maxOf(maxDelta,delta);totalFrames+=frames
            return got
        }
        for(line in File(root,"cases.tsv").readLines()){
            val (name,mode)=line.split('\t')
            val dir=File(root,name);val pcm=floats(File(dir,"source.f32"))
            if(mode=="direct"){
                val probs=infer(dir,pcm)
                for(s in StudioClassicFidelityPlan.Sensitivity.entries){
                    val p=StudioClassicFidelityPlan.fromProbabilities(pcm.size.toLong(),probs,s)
                    val (segments,groups)=verify(dir,s,p){g->g.materialize({at,n->pcm.copyOfRange(at.toInt(),at.toInt()+n)})}
                    segmentCount+=segments;groupCount+=groups;cases++
                    println("FIRERED EXACT $name $s frames=${probs.size} segments=$segments groups=$groups")
                }
            }else{
                check(mode=="scenes")
                val slices=File(dir,"scenes.tsv").readLines().map{it.split('\t')}
                val probabilities=mutableMapOf<Int,FloatArray>()
                for(s in StudioClassicFidelityPlan.Sensitivity.entries){
                    val result=StudioClassicFidelityPlan.prepareFromProbabilities(pcm.size.toLong(),
                        {at,n->pcm.copyOfRange(at.toInt(),at.toInt()+n)},s,probabilities={slice,read->
                            val i=slice.index;check(i<slices.size);val expected=slices[i]
                            check(expected[0].toInt()==i&&expected[1].toDouble()==slice.asrOffsetSeconds&&
                                expected[2].toDouble()==slice.asrEndSeconds&&expected[3].toLong()==slice.startSample&&
                                expected[4].toLong()==slice.endSample){"Fidelity Semantic padded slice differs from pinned vendor"}
                            val d=File(dir,"scene-$i")
                            val local=read(0L,slice.sampleCount.toInt())
                            check(local.contentEquals(floats(File(d,"scene.f32"))))
                            probabilities.getOrPut(i){infer(d,local)}
                        })
                    check(result.scenes.size==slices.size&&!result.asrReady&&!result.subtitleExportAllowed)
                    for(scene in result.scenes){
                        val i=scene.slice.index;val d=File(dir,"scene-$i")
                        val (segments,groups)=verify(d,s,scene.vad){g->result.materialize(i,g)}
                        segmentCount+=segments;groupCount+=groups;cases++
                        println("FIRERED EXACT $name $s scene=$i frames=${scene.vad.decisions.size} segments=$segments groups=$groups")
                    }
                }
            }
        }
        check(cases>12&&groupCount>0)
        println("FIDELITY_OFFICIAL_DFSMN_JAVA_ORT_EXACT_GEOMETRY native_rows=$totalFrames profile_cases=$cases segments=$segmentCount groups=$groupCount max_probability_delta=$maxDelta source_frontend=actual_native_kaldi_cmvn asr=false export=false")
    }
}
