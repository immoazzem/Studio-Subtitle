package com.studiosubtitle

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/**
 * Debug-only CPU verifier for two self-contained graphs deterministically derived from
 * the official multilingual Whisper *tiny* checkpoint. Not the Fidelity large-v2
 * model, a model picker, an app download path, a full beam decoder or an export path.
 * Trusted output hashes match independent ARM64 and x86_64 exports; no caller-selected digest.
 */
internal object StudioFidelityTinyDecoder {
    const val checkpointSha = "65147644a518d12f04e32d6f3b26facc3f8dd46e5390956a9424a650c0ce22b9"
    const val encoderSha = "e1053e92e243db88384c46ac0bea9b3300a6d73639e0095896df51acca64ed7d"
    const val decoderSha = "b8e1f1ae9e1ff7aa926575974fda547e14b7384596266f896c6cae2df8973a4c"
    const val vocabulary = 51865
    const val samplesPerMel = 80 * 3000
    const val encodedSize = 1500 * 384
    const val maxPrefix = 229 // 224 sampled text tokens plus 5 supervised alignment specials.
    private val env get() = OrtEnvironment.getEnvironment()
    private val melShape = longArrayOf(1, 80, 3000)
    private val encodedShape = longArrayOf(1, 1500, 384)

    internal fun graphBytes(f: File, sha: String, limit: Int, checkCancelled: ()->Unit = {}): ByteArray {
        require(sha.matches(Regex("[0-9a-f]{64}")))
        val p = f.toPath()
        require(Files.isRegularFile(p, LinkOption.NOFOLLOW_LINKS))
        checkCancelled()
        val n = Files.size(p)
        require(n in 1..limit.toLong()) { "Unexpected graph size." }
        val bytes = ByteArray(n.toInt())
        Files.newInputStream(p, LinkOption.NOFOLLOW_LINKS).use { input ->
            var pos = 0
            while (pos < bytes.size) {
                checkCancelled()
                val read = input.read(bytes, pos, minOf(65536, bytes.size - pos))
                require(read > 0)
                pos += read
            }
            require(input.read() == -1)
        }
        checkCancelled()
        val computed = MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") { "%02x".format(it.toInt() and 255) }
        require(computed == sha) { "Official fixture graph checksum mismatch." }
        return bytes
    }
    private fun verify(info: Any?, t: OnnxJavaType, shape: LongArray) {
        require(info is TensorInfo && info.type == t && info.shape.contentEquals(shape)) {
            "Unexpected official Whisper tiny graph tensor ABI."
        }
    }
    private fun out(results: OrtSession.Result, name: String, shape: LongArray): FloatArray {
        val y = results.get(name).orElseThrow { IllegalStateException("Expected " + name) } as OnnxTensor
        verify(y.info, OnnxJavaType.FLOAT, shape)
        val b = y.floatBuffer
        val a = FloatArray(b.remaining()); b.get(a)
        require(a.all { it.isFinite() })
        return a
    }
    internal class Graphs(private val encoder: OrtSession, private val decoder: OrtSession) {
        init {
            require(encoder.inputNames == setOf("mel") && encoder.outputNames == setOf("features"))
            require(decoder.inputNames == setOf("tokens", "features") && decoder.outputNames == setOf("logits"))
            verify(encoder.inputInfo.getValue("mel").info, OnnxJavaType.FLOAT, melShape)
            verify(encoder.outputInfo.getValue("features").info, OnnxJavaType.FLOAT, encodedShape)
            verify(decoder.inputInfo.getValue("tokens").info, OnnxJavaType.INT64, longArrayOf(1,-1))
            verify(decoder.inputInfo.getValue("features").info, OnnxJavaType.FLOAT, encodedShape)
            verify(decoder.outputInfo.getValue("logits").info, OnnxJavaType.FLOAT, longArrayOf(1,-1,vocabulary.toLong()))
        }
        fun encode(mel: FloatArray): FloatArray {
            require(mel.size == samplesPerMel && mel.all { it.isFinite() })
            return OnnxTensor.createTensor(env, FloatBuffer.wrap(mel), melShape).use { input ->
                encoder.run(mapOf("mel" to input)).use { r -> out(r, "features", encodedShape) }
            }
        }
        fun logits(features: FloatArray, tokens: IntArray): FloatArray {
            require(features.size == encodedSize && features.all { it.isFinite() })
            require(tokens.size in 1..maxPrefix && tokens.all { it in 0 until vocabulary })
            return OnnxTensor.createTensor(env, FloatBuffer.wrap(features), encodedShape).use { f ->
                val ids = LongArray(tokens.size) { tokens[it].toLong() }
                OnnxTensor.createTensor(env, LongBuffer.wrap(ids), longArrayOf(1,ids.size.toLong())).use { t ->
                    decoder.run(mapOf("features" to f, "tokens" to t)).use { r ->
                        out(r, "logits", longArrayOf(1, ids.size.toLong(), vocabulary.toLong()))
                    }
                }
            }
        }
    }
    fun <T> use(encoder: File, decoder: File, checkCancelled: ()->Unit = {}, block: (Graphs)->T): T {
        return OrtSession.SessionOptions().use { opts ->
            opts.setIntraOpNumThreads(1); opts.setInterOpNumThreads(1); opts.setCPUArenaAllocator(false)
            env.createSession(graphBytes(encoder, encoderSha, 64*1024*1024, checkCancelled),opts).use { enc ->
                env.createSession(graphBytes(decoder, decoderSha, 192*1024*1024, checkCancelled),opts).use { dec ->
                    checkCancelled(); block(Graphs(enc, dec))
                }
            }
        }
    }
}
