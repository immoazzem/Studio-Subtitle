package com.studiosubtitle

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/** Test-only desktop-default Silero 4.0 adapter. Sequential, one CPU session per scan. */
internal object StudioSileroV4TrialOrt {
    const val modelBytes = 1_807_522
    const val modelSha256 = "a35ebf52fd3ce5f1469b2a36158dba761bc47b973ea3382b3186ca15b1f5af28"
    const val source = "https://raw.githubusercontent.com/snakers4/silero-vad/915dd3d639b8333a52e001af095f87c5b7f1e0ac/files/silero_vad.onnx"
    private const val maxSamples = 1_920_000L
    private val stateShape get() = longArrayOf(2,1,64)
    data class EndState(val h: FloatArray, val c: FloatArray)
    internal fun verifiedBytes(file: File, checkCancelled: () -> Unit): ByteArray {
        checkCancelled()
        val path = file.toPath()
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) == modelBytes.toLong()) {
            "Expected the exact preloaded Silero 4.0 model."
        }
        val data = ByteArray(modelBytes)
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { f ->
            var done = 0
            while (done < data.size) {
                checkCancelled()
                val count = f.read(data, done, minOf(64 * 1024, data.size - done))
                require(count > 0) { "Silero model ended before its pinned length." }
                digest.update(data, done, count)
                done += count
            }
            require(f.read() == -1) { "Silero model grew past its pinned length." }
        }
        checkCancelled()
        val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
        require(actual == modelSha256) { "Silero model failed the pinned checksum." }
        return data // Create session from these exact verified bytes, not a second filename read.
    }


    private fun floats(n: Int) = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

    fun scan(
        model: File, samples: Long, read: (Long, Int) -> FloatArray,
        framesPerRead: Int = 32,
        checkCancelled: () -> Unit = {},
        consume: (Long, FloatArray) -> Unit,
    ): EndState {
        require(samples in 0..maxSamples && framesPerRead in 1..128)
        val bytes=verifiedBytes(model,checkCancelled)
        val env=OrtEnvironment.getEnvironment()
        val signal=floats(512)
        val h=floats(128)
        val c=floats(128)
        val sr=ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder()).asLongBuffer()
        sr.put(0,16_000L)
        val total=samples/512+1 // Original FW always pads one through 512 samples.
        OrtSession.SessionOptions().use { opts ->
            opts.setInterOpNumThreads(1); opts.setIntraOpNumThreads(1); opts.setCPUArenaAllocator(false)
            env.createSession(bytes,opts).use { session ->
                validate(session)
                OnnxTensor.createTensor(env,signal,longArrayOf(1,512)).use { input ->
                    OnnxTensor.createTensor(env,sr,longArrayOf()).use { rate ->
                        OnnxTensor.createTensor(env,h,stateShape).use { hs ->
                            OnnxTensor.createTensor(env,c,stateShape).use { cs ->
                                val inputs=mapOf("input" to input,"sr" to rate,"h" to hs,"c" to cs)
                                var frame=0L
                                while(frame<total) {
                                    checkCancelled()
                                    val count=minOf(framesPerRead.toLong(),total-frame).toInt()
                                    val start=frame*512
                                    val real=minOf(count*512L,samples-start).toInt().coerceAtLeast(0)
                                    val pcm=if(real==0) FloatArray(0) else read(start,real)
                                    require(pcm.size==real && pcm.all { it.isFinite() && it in -1f..1f })
                                    val probabilities=FloatArray(count)
                                    for(i in 0 until count) {
                                        checkCancelled()
                                        for(j in 0 until 512) signal.put(j,pcm.getOrElse(i*512+j) { 0f })
                                        session.run(inputs).use { result ->
                                            val probability=tensor(result,"output",longArrayOf(1,1),1).get()
                                            check(probability in 0f..1f)
                                            probabilities[i]=probability
                                            for((name,target) in listOf("hn" to h,"cn" to c)) {
                                                val data=tensor(result,name,stateShape,128)
                                                for(j in 0 until 128) {
                                                    val x=data.get()
                                                    check(x.isFinite())
                                                    target.put(j,x)
                                                }
                                            }
                                        }
                                        checkCancelled()
                                    }
                                    consume(frame,probabilities)
                                    frame+=count
                                }
                            }
                        }
                    }
                }
            }
        }
        checkCancelled()
        return EndState(FloatArray(128) { h.get(it) },FloatArray(128) { c.get(it) })
    }

    private fun tensor(result: OrtSession.Result,name:String,shape:LongArray,length:Int): FloatBuffer {
        val value=result.get(name).orElse(null) as? OnnxTensor ?: error("Silero 4.0 output missing.")
        kotlin.check(value.info.type==OnnxJavaType.FLOAT && value.info.shape.contentEquals(shape))
        val out=value.floatBuffer ?: error("Silero 4.0 Float32 output missing.")
        kotlin.check(out.remaining()==length)
        return out
    }

    private fun validate(session: OrtSession) {
        val inputs=session.inputInfo
        val outputs=session.outputInfo
        fun info(value:ai.onnxruntime.ValueInfo?,type:OnnxJavaType,vararg shape:Long) {
            val t=value as? TensorInfo ?: error("Silero 4.0 node missing.")
            check(t.type==type && t.shape.contentEquals(shape)) { "Silero 4.0 model ABI mismatch." }
        }
        check(inputs.keys==setOf("input","sr","h","c") && outputs.keys==setOf("output","hn","cn"))
        info(inputs["input"]?.info,OnnxJavaType.FLOAT,-1,-1)
        info(inputs["sr"]?.info,OnnxJavaType.INT64)
        for(n in listOf("h","c")) info(inputs[n]?.info,OnnxJavaType.FLOAT,2,-1,64)
        info(outputs["output"]?.info,OnnxJavaType.FLOAT,-1,1)
        for(n in listOf("hn","cn")) info(outputs[n]?.info,OnnxJavaType.FLOAT,2,-1,64)
    }
}
