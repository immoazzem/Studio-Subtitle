package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.abs

/** No oracle token, word, head, attention, matrix, timing or prompt-dependent alignment prefix
 * is fed into Kotlin decisions. Read expected results only after its own recognize → align. */
internal object FidelityTinyAlignmentCli {
    private fun floats(f:File):FloatArray{
        val b=ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(b.remaining()).also{b.get(it)}
    }
    private fun maxError(a:FloatArray,b:FloatArray):Double{
        check(a.size==b.size&&b.all{it.isFinite()})
        return a.indices.maxOf{abs(a[it].toDouble()-b[it])}
    }
    @JvmStatic fun main(args:Array<String>){
        val root=File(args.single());var trials=0;var qks=0;var cells=0;var pairs=0;var words=0;var texts=0
        var maxQk=0.0;var maxM=0.0;var maxProb=0.0;var maxFrozen=0.0
        val backend=File(root,"align-cpu.txt").readText().trim()
        val arch=System.getProperty("os.arch").lowercase()
        val lanes=when(backend){
            "aarch64 DEFAULT"->4.also{check(arch=="aarch64")}
            "aarch64 SVE256"->8.also{check(arch=="aarch64")}
            "x86_64 AVX2"->8.also{check(arch=="amd64"||arch=="x86_64")}
            "x86_64 AVX512"->16.also{check(arch=="amd64"||arch=="x86_64")}
            else->error("Unsupported pinned PyTorch backend.")
        }
        StudioFidelityTinyDecoder.use(File(root,"encoder.onnx"),File(root,"decoder.onnx")){m->
            StudioFidelityTinyAligner.use(File(root,"alignment.onnx"),File(root,"multilingual.tiktoken")){a->
                for(case in listOf("speech","quiet-prompt")){
                    val d=File(root,case);val p=File(d,"initial.tsv").readText().substringBefore('\t')
                    val prompt=if(p=="-")intArrayOf() else p.split(',').map{it.toInt()}.toIntArray()
                    val pcm=floats(File(d,"pcm.f32"));val window=StudioFidelityOpenAiMel.fromPcm(pcm).window(0)!!
                    for((which,mel) in listOf("jni" to window.values,"torch" to floats(File(d,"mel.f32")))){
                        val features=m.encode(mel)
                        val recog=StudioFidelityTinyBeam2.recognize(m,features,prompt,if(case=="speech")1.0 else 1.2,null){ }
                        check(recog.natural && recog.result.padded==0)
                        val tokens=recog.result.candidates[recog.result.winner].ids.filter{it<50257}.toIntArray()
                        val trace=a.align(m,features,tokens,window.framesRead,lanes)
                        val allIds=recog.result.candidates[recog.result.winner].ids
                        val q=StudioFidelityWordPost.commit(allIds,0,window.framesRead)
                        val owned=when {
                            q.text.isEmpty()->emptyList()
                            q.text==tokens.toList()->trace.words
                            else->a.align(m,features,q.text.toIntArray(),window.framesRead,lanes).words
                        }
                        FidelityWordPostCli.actual(case,which,d,q,owned)
                        val dq=maxError(trace.qk,floats(File(d,"align-qk.f32")))
                        val dm=maxError(trace.matrix,floats(File(d,"align-matrix.f32")))
                        check(dq<=0.01 && dm<=0.001){"QK/matrix comparison failed: "+listOf(case,which,dq,dm)}
                        val b=ByteBuffer.wrap(File(d,"align-path.i32").readBytes()).order(ByteOrder.LITTLE_ENDIAN)
                        val path=List(b.remaining()/8){b.int to b.int}
                        check(!b.hasRemaining()&&trace.path==path){"DTW path mismatch: "+listOf(case,which,trace.path.size,path.size)}
                        val expected=File(d,"align-words.tsv").readLines()
                        check(expected.size==trace.words.size)
                        var dp=0.0;val truths=DoubleArray(expected.size);var idx=0
                        expected.zip(trace.words).forEach{(s,w)->
                            val(txt,ids,start,end,prob)=s.split('\t')
                            check(Base64.getDecoder().decode(txt).toString(Charsets.UTF_8)==w.text &&
                                ids.split(',').map{it.toInt()}==w.ids && start.toInt()==w.startTick && end.toInt()==w.endTick)
                            truths[idx++]=prob.toDouble();dp=maxOf(dp,abs(w.probability-prob.toDouble()))
                        }
                        // Isolate sources without silently relaxing the end-to-end 1e-4 threshold.
                        // The diagnostics below do not feed the reporting path above.
                        val query=StudioFidelityTinyPolicy.initial(intArrayOf())+intArrayOf(50363)+tokens+intArrayOf(50257)
                        fun confidence(logits:FloatArray):Double{
                            val probs=StudioFidelityTinyAlignment.tokenProbs(logits,tokens,lanes=lanes)
                            var k=0
                            return trace.words.mapIndexed{i,w->
                                val split=(k until k+w.ids.size).map{probs[it].toDouble()};k+=w.ids.size
                                abs(split.average()-truths[i])
                            }.max()
                        }
                        val frozen=confidence(floats(File(d,"align-logits.f32")))
                        val refFeatures=floats(File(d,"align-encoded.f32"))
                        val sameFeatures=confidence(m.logits(refFeatures,query))
                        check(frozen<=1.0e-6){"Frozen official logits must reconstruct official probability: "+frozen}
                        maxFrozen=maxOf(maxFrozen,frozen)
                        println("SUPERVISED_PROBABILITY_ISOLATION "+listOf(backend,case,which,dp,frozen,sameFeatures))
                        maxQk=maxOf(maxQk,dq);maxM=maxOf(maxM,dm);maxProb=maxOf(maxProb,dp)
                        trials++;qks+=trace.qk.size;cells+=trace.matrix.size;pairs+=path.size;words+=expected.size;texts+=tokens.size
                        println("TINY_ALIGNMENT "+listOf(case,which,tokens.size,path.size,expected.size,dq,dm,dp))
                    }
                }
            }
        }
        check(trials==4)
        println("VERIFIED_NAMED_TINY_RAW_WORD_TIMES trials="+trials+" rawQKs="+qks+" matrixCells="+cells+
            " dtwPairs="+pairs+" wordRecords="+words+" textIDs="+texts+" maxRawQk="+maxQk+" maxMatrix="+maxM+" maxWordProbability="+maxProb+" frozenLogitsProbability="+maxFrozen)
        check(maxProb<=0.0001){"End-to-end confidence not verified at 0.0001; no full candidate. max="+maxProb}
    }
}
