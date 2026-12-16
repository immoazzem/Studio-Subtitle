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

/** Instrumentation helper. Owns one CPU session per call; no network or shared model state. */
internal object StudioSileroV6TrialOrt {
    private const val modelBytes = 1_249_744
    private const val modelSha256 = "914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9"
    private const val maxSamples = 120L * 16_000
    private val stateShape get() = longArrayOf(1, 1, 128)
    data class EndState(val h: FloatArray, val c: FloatArray)

    internal fun verifiedBytes(file: File, checkCancelled: () -> Unit): ByteArray {
        checkCancelled()
        val path = file.toPath()
        require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) == modelBytes.toLong()) {
            "Expected the exact preloaded Silero V6 test model."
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

    fun scan(
        model: File,
        samples: Long,
        read: (Long, Int) -> FloatArray,
        rowsPerBatch: Int = 256,
        checkCancelled: () -> Unit = {},
        consume: (firstFrame: Long, probabilities: FloatArray) -> Unit,
    ): EndState {
        checkCancelled()
        require(samples in 0..maxSamples && rowsPerBatch in 1..512)
        val bytes = verifiedBytes(model, checkCancelled)
        var h = FloatArray(128)
        var c = FloatArray(128)
        val env = OrtEnvironment.getEnvironment() // Process singleton; never close it here.
        OrtSession.SessionOptions().use { options ->
            options.setInterOpNumThreads(1)
            options.setIntraOpNumThreads(1)
            options.setCPUArenaAllocator(false)
            // CPU-only (default). Do not register NNAPI or other accelerators.
            env.createSession(bytes, options).use { session ->
                checkCancelled()
                validateModel(session)
                StudioSileroV6Frames.visit(samples, read, rowsPerBatch, checkCancelled) { offset, rows, packet ->
                    checkCancelled()
                    val next = infer(env, session, rows, packet, h, c)
                    checkCancelled()
                    h = next.h
                    c = next.c
                    consume(offset, next.probabilities)
                }
            }
        }
        checkCancelled()
        return EndState(h,c)
    }

    private data class Output(val probabilities: FloatArray, val h: FloatArray, val c: FloatArray)

    private fun infer(
        env: OrtEnvironment, session: OrtSession, rows: Int, input: FloatArray, h: FloatArray, c: FloatArray,
    ): Output {
        require(rows in 1..512 && input.size == rows * 576 && h.size == 128 && c.size == 128)
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(rows.toLong(),576)).use { audio ->
            OnnxTensor.createTensor(env, FloatBuffer.wrap(h), stateShape).use { hs ->
                OnnxTensor.createTensor(env, FloatBuffer.wrap(c), stateShape).use { cs ->
                    session.run(mapOf("input" to audio,"h" to hs,"c" to cs)).use { result ->
                        fun values(name: String, shape: LongArray, count: Int): FloatArray {
                            val tensor = result.get(name).orElse(null) as? OnnxTensor
                                ?: error("Invalid Silero output tensor.")
                            check(tensor.info.type == OnnxJavaType.FLOAT && tensor.info.shape.contentEquals(shape))
                            val buffer = tensor.floatBuffer ?: error("Invalid Silero Float32 output.")
                            check(buffer.remaining() == count)
                            return FloatArray(count).also {
                                buffer.get(it)
                                check(it.all(Float::isFinite))
                            }
                        }
                        val probs = values("speech_probs",longArrayOf(rows.toLong()),rows)
                        check(probs.all { it in 0f..1f })
                        return Output(probs,values("hn",stateShape,128),values("cn",stateShape,128))
                    }
                }
            }
        }
    }

    private fun validateModel(session: OrtSession) {
        fun checkInfo(info: ai.onnxruntime.ValueInfo?, expected: LongArray) {
            val tensor = info as? TensorInfo ?: error("Invalid Silero model node.")
            check(tensor.type == OnnxJavaType.FLOAT && tensor.shape.contentEquals(expected)) {
                "Silero V6 tensor shape/type mismatch."
            }
        }
        val inputs=session.inputInfo
        val outputs=session.outputInfo
        check(inputs.keys==setOf("input","h","c") && outputs.keys==setOf("speech_probs","hn","cn"))
        checkInfo(inputs["input"]?.info,longArrayOf(-1,576))
        checkInfo(inputs["h"]?.info,stateShape)
        checkInfo(inputs["c"]?.info,stateShape)
        checkInfo(outputs["speech_probs"]?.info,longArrayOf(-1))
        checkInfo(outputs["hn"]?.info,stateShape)
        checkInfo(outputs["cn"]?.info,stateShape)
    }
}
