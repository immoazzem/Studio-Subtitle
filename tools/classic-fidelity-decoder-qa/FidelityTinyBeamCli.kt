package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/** Independent JNI PCM + Kotlin/ORT beam. Oracle rows are consumed only by assertions,
 * never to seed a beam or determine its stopping point. */
internal object FidelityTinyBeamCli {
    private fun floats(f:File):FloatArray {
        require(f.length() in 4..4_000_000 && f.length()%4==0L)
        val b=ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(b.remaining()).also{b.get(it)}
    }
    private fun ids(s:String)=if(s=="-") emptyList() else s.split(',').map(String::toInt)
    private class Evidence(f:File){
        private val lines=f.readLines().iterator()
        var maxScore=0.0; var states=0; var decisions=0
        fun next(tag:String):List<String> {
            val a=lines.next().split('\t');check(a.first()==tag){"Expected "+tag+", got "+a};return a.drop(1)
        }
        fun sameHyp(tag:String,h:StudioFidelityTinyBeam2.Hyp){
            val (seq,score)=next(tag)
            check(h.ids==ids(seq)){tag+": "+h.ids+" != "+seq}
            val delta=abs(h.sum.toDouble()-score.toDouble())
            maxScore=maxOf(maxScore,delta);states++
            check(delta<=0.002){"beam cumulative log probability delta="+delta}
        }
        fun frame(f:StudioFidelityTinyBeam2.Frame) {
            val(step,complete,sources)=next("STEP")
            decisions++;check(decisions==step.toInt() && (complete=="1")==f.complete && f.sources==ids(sources)){
                "Wrong beam decisions/source IDs at step "+step+": "+f.sources+" vs "+sources
            }
            f.live.forEach{sameHyp("LIVE",it)};f.finished.forEach{sameHyp("FIN",it)}
        }
        fun end()=check(!lines.hasNext())
    }
    @JvmStatic fun main(args:Array<String>){
        val root=File(args.single());var trials=0;var natural=0;var steps=0;var states=0
        var maxCum=0.0;var maxAvg=0.0;var maxNs=0.0;var idsVerified=0;var timeIds=0
        StudioFidelityTinyDecoder.use(File(root,"encoder.onnx"),File(root,"decoder.onnx")){m->
            for(case in listOf("speech","quiet-prompt")){
                val d=File(root,case)
                val prompt=ids(File(d,"initial.tsv").readText().substringBefore('\t')).toIntArray()
                val native=StudioFidelityOpenAiMel.fromPcm(floats(File(d,"pcm.f32"))).window(0)!!.values
                for((input,mel) in listOf("jni" to native,"torch" to floats(File(d,"mel.f32")))){
                    val feats=m.encode(mel)
                    val limits=if(case=="speech") listOf(null,3) else listOf(null)
                    for(limit in limits) {
                        val patience=if(case=="speech")1.0 else 1.2
                        val e=Evidence(File(d,"beam-"+(limit?:"full")+".tsv"))
                        val r=StudioFidelityTinyBeam2.recognize(m,feats,prompt,patience,limit,e::frame)
                        val out=r.result
                        check(out.padded==e.next("PAD").single().toInt())
                        out.candidates.forEach{e.sameHyp("CAND",it)}
                        check(out.winner==e.next("WIN").single().toInt())
                        val (winIds,avg,noSpeech)=e.next("RESULT");e.end()
                        val win=out.candidates[out.winner].ids
                        check(win==ids(winIds));val da=abs(out.avgLogprob-avg.toDouble());val dn=abs(r.noSpeech-noSpeech.toDouble())
                        check(da<0.0001 && dn<0.0001)
                        if(limit==null)check(r.natural && out.padded==0) else check(!r.natural && out.padded>0)
                        maxCum=maxOf(maxCum,e.maxScore);maxAvg=maxOf(maxAvg,da);maxNs=maxOf(maxNs,dn)
                        trials++;natural+=if(r.natural)1 else 0;steps+=r.frames;states+=e.states
                        idsVerified+=win.size;timeIds+=win.count{it>=StudioFidelityTinyPolicy.firstTimestamp}
                        println("TINY_BEAM_WINDOW "+listOf(case,input,limit?:"natural",r.frames,out.winner,win.size,out.padded,e.maxScore))
                    }
                }
            }
        }
        check(trials==6 && natural==4)
        println("VERIFIED_TINY_BEAM2 trials="+trials+" natural="+natural+" capped="+(trials-natural)+" frames="+steps+
            " checkedHypotheses="+states+" winnerTokenIDs="+idsVerified+" timestampIDs="+timeIds+
            " maxAbsCumulative="+maxCum+" maxAbsAverage="+maxAvg+" maxAbsNoSpeech="+maxNs)
    }
}

