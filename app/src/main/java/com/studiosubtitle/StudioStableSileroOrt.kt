package com.studiosubtitle

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import ai.onnxruntime.ValueInfo
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/**
 * Separate Stable-ts source-audio silence detector candidate (Silero official opset 16).
 * Pinned official model 446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4 (MIT).
 * This is NOT Fast Whisper's decoder-input h/c model. Single CPU session per scan,
 * no network, no shared recurrent state, 512 source samples + 64 context samples.
 * Native ONNX Runtime Java binding is shared with Android; Android inference gate
 * remains distinct from the host tests. This module is not selected by production UI.
 */
internal object StudioStableSileroOrt {
    const val MODEL_BYTES = 2_204_103
    const val MODEL_SHA = "f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"
    private const val maxSamples=120L*16000
    private val recurrentShape get()=longArrayOf(2,1,128)

    internal fun verifiedBytes(file:File, checkCancelled:()->Unit):ByteArray {
        checkCancelled()
        val path=file.toPath()
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)&&Files.size(path)==MODEL_BYTES.toLong()){
            "Expected the pinned official Stable-ts silence model; no initial Faster VAD fallback."
        }
        val data=ByteArray(MODEL_BYTES)
        val digest=MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS).use { f->
            var done=0
            while(done<data.size){
                checkCancelled()
                val n=f.read(data,done,minOf(64*1024,data.size-done))
                require(n>0){"Truncated Stable-ts silence model."}
                digest.update(data,done,n)
                done+=n
            }
            require(f.read()==-1){"Stable-ts silence model grew during verification."}
        }
        checkCancelled()
        val actual=digest.digest().joinToString(""){"%02x".format(it.toInt() and 255)}
        require(actual==MODEL_SHA){"Stable-ts silence model checksum differs."}
        return data // Load these exact bytes; don't reopen a mutable pathname.
    }

    /** One sequential row per ceil(samples/512), no padded sentinel row on an exact boundary. */
    internal fun visitFrames(samples:Long,read:(Long,Int)->FloatArray,checkCancelled:()->Unit={},
                            consume:(Int,FloatArray)->Unit){
        checkCancelled()
        require(samples in 0..maxSamples)
        val context=FloatArray(64)
        var offset=0L;var row=0
        while(offset<samples){
            checkCancelled()
            val n=minOf(512L,samples-offset).toInt()
            val next=read(offset,n)
            require(next.size==n&&next.all{it.isFinite()&&it in -1f..1f}){"Expected bounded finite source PCM."}
            val packet=FloatArray(576)
            context.copyInto(packet)
            next.copyInto(packet,64)
            // Upstream state context comes from the last 64 of the *padded* input.
            packet.copyInto(context,0,512,576)
            checkCancelled()
            consume(row,packet)
            offset+=n;row++
        }
        checkCancelled()
    }

    fun scan(model:File,samples:Long,read:(Long,Int)->FloatArray,checkCancelled:()->Unit={}):FloatArray {
        checkCancelled()
        require(samples in 0..maxSamples)
        // Fail closed on missing/wrong model even for an empty request.
        val bytes=verifiedBytes(model,checkCancelled)
        val probabilities=FloatArray(((samples+511)/512).toInt())
        if(samples==0L)return probabilities
        var state=FloatArray(256)
        val env=OrtEnvironment.getEnvironment()
        OrtSession.SessionOptions().use { options->
            options.setInterOpNumThreads(1)
            options.setIntraOpNumThreads(1)
            options.setCPUArenaAllocator(false)
            env.createSession(bytes,options).use { session->
                checkCancelled()
                validate(session)
                OnnxTensor.createTensor(env,LongBuffer.wrap(longArrayOf(16000L)),longArrayOf()).use { sr->
                    visitFrames(samples,read,checkCancelled){row,packet->
                        OnnxTensor.createTensor(env,FloatBuffer.wrap(packet),longArrayOf(1,576)).use { audio->
                            OnnxTensor.createTensor(env,FloatBuffer.wrap(state),recurrentShape).use { recurrent->
                                session.run(mapOf("input" to audio,"state" to recurrent,"sr" to sr)).use { result->
                                    val out=values(result,"output",longArrayOf(1,1),1).single()
                                    check(out in 0f..1f){"Invalid Stable-ts silence probability."}
                                    state=values(result,"stateN",recurrentShape,256)
                                    probabilities[row]=out
                                }
                            }
                        }
                        checkCancelled()
                    }
                }
            }
        }
        checkCancelled()
        return probabilities
    }

    private fun values(result:OrtSession.Result,name:String,shape:LongArray,count:Int):FloatArray {
        val tensor=result.get(name).orElse(null) as? OnnxTensor ?: error("Missing Stable-ts detector output: $name")
        check(tensor.info.type==OnnxJavaType.FLOAT&&tensor.info.shape.contentEquals(shape))
        val buffer=tensor.floatBuffer?:error("Invalid Stable-ts Float32 output")
        check(buffer.remaining()==count)
        return FloatArray(count).also { out->buffer.get(out);check(out.all(Float::isFinite)) }
    }

    private fun validate(s:OrtSession){
        fun checkInfo(info:ValueInfo?,shape:LongArray,type:OnnxJavaType){
            val t=info as? TensorInfo ?: error("Missing Stable-ts detector tensor")
            check(t.type==type&&t.shape.contentEquals(shape)){"Stable-ts candidate graph/type/shape differs"}
        }
        val i=s.inputInfo;val o=s.outputInfo
        check(i.keys==setOf("input","state","sr")&&o.keys==setOf("output","stateN"))
        checkInfo(i["input"]?.info,longArrayOf(-1,-1),OnnxJavaType.FLOAT)
        checkInfo(i["state"]?.info,longArrayOf(2,-1,128),OnnxJavaType.FLOAT)
        checkInfo(i["sr"]?.info,longArrayOf(),OnnxJavaType.INT64)
        checkInfo(o["output"]?.info,longArrayOf(-1,1),OnnxJavaType.FLOAT)
        checkInfo(o["stateN"]?.info,longArrayOf(2,-1,128),OnnxJavaType.FLOAT)
    }
}
