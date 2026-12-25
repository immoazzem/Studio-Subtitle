package com.studiosubtitle

import ai.onnxruntime.*
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Base64

/** Diagnostic CPU runtime for the named OpenAI Whisper Tiny's six selected cross-attention heads.
 * The asset is not accepted by model download UI, not bundled, and cannot enable timed SRT export. */
internal object StudioFidelityTinyAligner{
    const val attentionSha="5cf35c2defab37df3d68095f663d333ea2f9c54dce84d584caa434ca2a9f645d"
    private const val ranksSha="b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126"
    data class Trace(val qk:FloatArray,val matrix:FloatArray,val path:List<Pair<Int,Int>>,
                     val words:List<StudioFidelityTinyAlignment.Word>)
    private val env get()=OrtEnvironment.getEnvironment()
    private fun abi(info:Any?,type:OnnxJavaType,vararg dims:Long){
        require(info is TensorInfo && info.type==type && info.shape.contentEquals(dims)){"Unexpected alignment graph ABI."}
    }
    internal class Runtime(private val session:OrtSession, ranks:ByteArray) {
        private val lookup=arrayOfNulls<ByteArray>(50257)
        init{
            require(session.inputNames==setOf("tokens","features")&&session.outputNames==setOf("qk"))
            abi(session.inputInfo.getValue("tokens").info,OnnxJavaType.INT64,1,-1)
            abi(session.inputInfo.getValue("features").info,OnnxJavaType.FLOAT,1,1500,384)
            abi(session.outputInfo.getValue("qk").info,OnnxJavaType.FLOAT,6,-1,1500)
            ranks.toString(Charsets.US_ASCII).lineSequence().filter{it.isNotEmpty()}.forEach{line->
                val parts=line.split(' ');require(parts.size==2)
                val id=parts[1].toInt();require(id in lookup.indices && lookup[id]==null)
                lookup[id]=if(id==50256 && parts[0]=="=") byteArrayOf() else Base64.getDecoder().decode(parts[0])
            }
            require(lookup.all{it!=null})
        }
        fun decodeText(ids:List<Int>):String {
            val bytes=java.io.ByteArrayOutputStream()
            ids.forEach{ require(it in lookup.indices); bytes.write(lookup[it]!!) }
            return bytes.toByteArray().toString(Charsets.UTF_8)
        }
        fun align(m:StudioFidelityTinyDecoder.Graphs,features:FloatArray,text:IntArray,melFrames:Int,probabilityLanes:Int=4):Trace {
            require(text.size in 1..224 && text.all{it in 0 until 50257} && melFrames in 2..3000)
            require(features.size==StudioFidelityTinyDecoder.encodedSize && features.all{it.isFinite()})
            // Never reuse decoder prompt, timestamps, or <|startofprev|> for supervised alignment.
            val ids=StudioFidelityTinyPolicy.initial(intArrayOf())+intArrayOf(50363)+text+intArrayOf(50257)
            val n=ids.size
            val probs=StudioFidelityTinyAlignment.tokenProbs(m.logits(features,ids),text,lanes=probabilityLanes)
            val input=LongArray(n){ids[it].toLong()}
            val qk=OnnxTensor.createTensor(env,LongBuffer.wrap(input),longArrayOf(1,n.toLong())).use{t->
                OnnxTensor.createTensor(env,FloatBuffer.wrap(features),longArrayOf(1,1500,384)).use{f->
                    session.run(mapOf("tokens" to t,"features" to f)).use{r->
                        val q=r.get("qk").get() as OnnxTensor;abi(q.info,OnnxJavaType.FLOAT,6,n.toLong(),1500)
                        val buf=q.floatBuffer;FloatArray(buf.remaining()).also{buf.get(it)}
                    }
                }
            }
            val matrix=StudioFidelityTinyAlignment.matrix(qk,6,n,1500,melFrames)
            val path=StudioFidelityTinyAlignment.path(matrix,text.size+1,melFrames/2)
            val words=StudioFidelityTinyAlignment.words(text,probs,path){lookup[it]!!}
            return Trace(qk,matrix,path,words)
        }
    }
    fun <T> use(attention:File,ranks:File,checkCancelled:()->Unit={},body:(Runtime)->T):T{
        val bytes=StudioFidelityTinyDecoder.graphBytes(attention,attentionSha,125*1024*1024,checkCancelled)
        val vocab=StudioFidelityTinyDecoder.graphBytes(ranks,ranksSha,1024*1024,checkCancelled)
        return OrtSession.SessionOptions().use{o->
            o.setIntraOpNumThreads(1);o.setInterOpNumThreads(1);o.setCPUArenaAllocator(false)
            env.createSession(bytes,o).use{s->checkCancelled();body(Runtime(s,vocab))}
        }
    }
}
