package com.studiosubtitle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Layer substitution and authentic-logit replay for the first failing group, never an oracle-fed correctness pass. */
internal object FidelityMultiSceneProbe {
    private val P=StudioFidelityTinyPolicy
    private fun floats(d:File,f:String):FloatArray=ByteBuffer.wrap(File(d,f).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let{b->FloatArray(b.remaining()).also(b::get)}
    private fun ids(s:String)=if(s.isEmpty()) emptyList() else s.split(',').map(String::toInt)
    private data class Step(val complete:Boolean,val paths:List<List<Int>>)
    private fun first(a:List<Int>,b:List<Int>):Int { for(i in 0 until minOf(a.size,b.size))if(a[i]!=b[i])return i;return if(a.size==b.size)-1 else minOf(a.size,b.size) }
    private fun diff(a:FloatArray,b:FloatArray):String {check(a.size==b.size);var max=0.0;var n=0;for(i in a.indices){if(a[i].toRawBits()!=b[i].toRawBits())n++;max=maxOf(max,abs(a[i].toDouble()-b[i]))};return "$n/${a.size} max=$max"}
    fun run(d:File, candidate:FloatArray, model:StudioFidelityTinyDecoder.Graphs) {
        check(candidate.contentEquals(floats(d,"pcm.f32"))) { "Isolated group samples differ before MEL" }
        val steps=File(d,"steps.tsv").readLines().map{r->val v=r.split('\t');Step(v[0]=="1",v.drop(1).map(::ids))}
        val win=ids(File(d,"winner.txt").readText().trim());check(steps.size in 1..224&&steps.last().complete)
        val nativeMel=StudioFidelityOpenAiMel.fromPcm(candidate).window(0)!!.values
        val refMel=floats(d,"torch-mel.f32");val nativeEnc=model.encode(nativeMel);val subMelEnc=model.encode(refMel);val refEnc=floats(d,"torch-features.f32")
        println("MULTISCENE_PROBE_LAYERS inputSamples=${candidate.size} nativeMelVsTorch=${diff(nativeMel,refMel)} nativeEncVsTorch=${diff(nativeEnc,refEnc)} nativeEncUsingTorchMelVsTorch=${diff(subMelEnc,refEnc)}")
        fun run(label:String,feat:FloatArray){var i=0;var divergence=-1;var detail="-"
            val r=StudioFidelityTinyBeam2.recognize(model,feat,intArrayOf(),1.0,onFrame={f->val ref=steps.getOrNull(i)
                if(divergence<0&&(ref==null||f.complete!=ref.complete||f.live.map{it.ids}!=ref.paths)){
                    divergence=i+1;detail="candidateLast=${f.live.map{it.ids.lastOrNull()}} expectedLast=${ref?.paths?.map{it.lastOrNull()}}"};i++})
            val got=r.result.candidates[r.result.winner].ids
            println("MULTISCENE_PROBE_BEAM route=$label firstLiveDifference=$divergence $detail finalIdsEqual=${got==win} firstWinnerIdDifference=${first(got,win)} candidateTokens=${got.size} referenceTokens=${win.size}")
        }
        run("nativeMel_nativeEncoder",nativeEnc);run("torchMel_nativeEncoder",subMelEnc);run("torchEncoder",refEnc)
        for(useRaw in listOf(false,true)){
            val beam=StudioFidelityTinyBeam2(1.0);var previous=listOf(emptyList<Int>(),emptyList());var divergence=-1;var maskDiff=0
            for((i,ref) in steps.withIndex()){
                val gold=floats(d,"filtered-$i.f32");val raw=if(useRaw)floats(d,"raw-$i.f32")else gold
                check(gold.size==P.vocab*2&&raw.size==gold.size)
                val rows=(0..1).map{b->val slice=raw.copyOfRange(b*P.vocab,(b+1)*P.vocab);if(!useRaw)slice else
                    P.filtered(slice,previous[b].toIntArray()).also{w->for(k in w.indices)if(w[k].isFinite()!=gold[b*P.vocab+k].isFinite())maskDiff++}}
                val actual=beam.advance(rows);if(actual.complete!=ref.complete||actual.live.map{it.ids}!=ref.paths){divergence=i+1;break};previous=ref.paths
            }
            val equal=if(divergence<0){val r=beam.finalizeSearch();r.candidates[r.winner].ids==win}else false
            println("MULTISCENE_PROBE_REPLAY torch${if(useRaw)"Raw" else "Filtered"}Logits firstLiveDifference=$divergence policyMaskDifferences=$maskDiff finalIdsEqual=$equal")
        }
    }
}
