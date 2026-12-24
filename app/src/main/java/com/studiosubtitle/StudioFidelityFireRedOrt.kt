package com.studiosubtitle

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.File
import java.nio.FloatBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/**
 * QA-only candidate of the exact official Apache-2.0 offline FireRedVAD
 * DFSMN, exported from pinned 0.0.2 model code and weights. Receives the
 * official 80-bin Kaldi+CMVN features, including the isolated native QA frontend.
 * Never loads the app's unrelated GGUF VAD or ASR model. No app entry point
 * until Fidelity's actual native OpenAI Whisper recognition and the full app path are reviewed.
 */
internal object StudioFidelityFireRedOrt {
    const val MODEL_SOURCE_SHA="63f4fb1b00a6b8607c118dd48efc18d5e40d67d99b7bf9aa7a8d61540cf23d71"
    const val CMVN_SHA="c87f6f13edf0f0ec7535ddfc9cc3387d9268cb234b70182d566c5e2edf3ca473"
    const val MODEL_SOURCE_REVISION="3ffcd1a5a7315fd049e1826736677b37a9ca6043"
    private const val bins=80
    private const val maxGraphBytes=8*1024*1024
    internal fun verifiedBytes(file:File,expectedSha:String,checkCancelled:()->Unit={}):ByteArray{
        checkCancelled()
        require(expectedSha.length==64&&expectedSha.all{it in '0'..'9'||it in 'a'..'f'})
        val path=file.toPath()
        require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.size(path) in 1..maxGraphBytes.toLong()){
            "Missing bounded verified official FireRed candidate; no fallback."
        }
        val bytes=ByteArray(Files.size(path).toInt())
        val digest=MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS).use{input->
            var at=0
            while(at<bytes.size){
                checkCancelled();val n=input.read(bytes,at,minOf(65536,bytes.size-at))
                require(n>0);digest.update(bytes,at,n);at+=n
            }
            require(input.read()==-1)
        }
        checkCancelled()
        require(digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}==expectedSha){
            "Official FireRedVAD candidate graph checksum differs; no replacement model."
        }
        return bytes
    }
    /** Only known-valid isolated offline frames; official export traces the
     * non-streaming lookahead path for T>=2, not the scalar/empty edge case.
     * A new CPU session per scene; no recurrent or context state shared.
     */
    fun infer(file:File,expectedSha:String,features:FloatArray,frames:Int,checkCancelled:()->Unit={}):FloatArray{
        checkCancelled()
        require(frames in 2..StudioClassicFidelityPlan.frameCount(StudioClassicFidelityPlan.maxQaSamples)&&
            features.size==frames*bins){"Incomplete official FireRed feature tensor."}
        val data=features.copyOf()
        require(data.all(Float::isFinite)){"Nonfinite official FireRed feature tensor."}
        val bytes=verifiedBytes(file,expectedSha,checkCancelled)
        val env=OrtEnvironment.getEnvironment()
        OrtSession.SessionOptions().use{opts->
            opts.setIntraOpNumThreads(1);opts.setInterOpNumThreads(1);opts.setCPUArenaAllocator(false)
            env.createSession(bytes,opts).use{s->
                val input=s.inputInfo;val output=s.outputInfo
                require(input.keys==setOf("features")&&output.keys==setOf("probabilities"))
                fun tensorShape(info:TensorInfo?,shape:LongArray){
                    require(info!=null&&info.type==OnnxJavaType.FLOAT&&info.shape.contentEquals(shape)){
                        "Official FireRed graph tensor ABI differs."
                    }
                }
                tensorShape(input["features"]?.info as? TensorInfo,longArrayOf(1,-1,80))
                tensorShape(output["probabilities"]?.info as? TensorInfo,longArrayOf(1,-1,1))
                checkCancelled()
                OnnxTensor.createTensor(env,FloatBuffer.wrap(data),longArrayOf(1,frames.toLong(),80)).use{x->
                    s.run(mapOf("features" to x)).use{r->
                        val y=r.get("probabilities").orElse(null) as? OnnxTensor ?:error("Missing FireRed probabilities")
                        tensorShape(y.info,longArrayOf(1,frames.toLong(),1))
                        val out=y.floatBuffer?:error("FireRed output is not Float32")
                        require(out.remaining()==frames)
                        val probabilities=FloatArray(frames);out.get(probabilities)
                        require(probabilities.all{it.isFinite()&&it in 0f..1f}){"Invalid FireRed probabilities."}
                        checkCancelled();return probabilities
                    }
                }
            }
        }
    }
}
