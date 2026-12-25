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
    private const val stageReserve = 64L * 1024 * 1024
    private const val spaceCheckStride = 8L * 1024 * 1024

    /** Filesystem capacity, not an estimate of Java/native RAM. Subtract only after checking
     * the reserve: remaining + reserve can overflow when sizing a future large graph. */
    internal fun requireStageSpace(remaining: Long, usable: Long) {
        require(remaining >= 0)
        check(usable >= stageReserve && remaining <= usable - stageReserve) {
            "Cannot verify enough free device storage to stage this model and keep 64 MiB free."
        }
    }

    /** A real Tiny decoder graph is larger than a normal Android managed heap. Verify while
     * streaming to a private, distinct inode; ORT opens those exact bytes, not the mutable
     * source path. No full-weight Java byte array, graph substitution, or largeHeap setting. */
    internal fun <T> withVerifiedFile(f: File, expected: String, limit: Int, checkCancelled: () -> Unit,
                                      usableBytes: (File) -> Long = { it.usableSpace },
                                      body: (File) -> T): T {
        require(expected.matches(Regex("[0-9a-f]{64}")))
        val original = f.toPath().toAbsolutePath()
        require(Files.isRegularFile(original, LinkOption.NOFOLLOW_LINKS))
        val length = Files.size(original)
        require(length in 1..limit.toLong()) { "Unexpected graph size." }
        val dir = original.parent.resolve(".fidelity-verified-stage")
        Files.createDirectories(dir)
        require(Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
        checkCancelled()
        val stageDir = dir.toFile()
        // Each graph gets a fresh measurement on the actual destination filesystem.
        // An unlinked earlier graph can still occupy space while ORT has it mapped.
        requireStageSpace(length, usableBytes(stageDir))
        val tmp = Files.createTempFile(dir, "weight-", ".partial")
        try {
            val hash = MessageDigest.getInstance("SHA-256")
            val buf = ByteArray(65536)
            Files.newInputStream(original, LinkOption.NOFOLLOW_LINKS).use { src ->
                Files.newOutputStream(tmp).use { out ->
                    var remaining = length
                    var sinceSpaceCheck = 0L
                    while (remaining > 0) {
                        checkCancelled()
                        if (sinceSpaceCheck >= spaceCheckStride) {
                            requireStageSpace(remaining, usableBytes(stageDir))
                            sinceSpaceCheck = 0L
                        }
                        val n = src.read(buf, 0, minOf(remaining,buf.size.toLong()).toInt())
                        require(n > 0) { "Truncated model graph." }
                        hash.update(buf,0,n); out.write(buf,0,n); remaining -= n; sinceSpaceCheck += n
                    }
                    require(src.read() == -1) { "The model graph grew while being verified." }
                }
            }
            val actual = hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            require(actual == expected) { "Official fixture graph checksum mismatch." }
            checkCancelled()
            requireStageSpace(0, usableBytes(stageDir))
            return body(tmp.toFile())
        } finally { Files.deleteIfExists(tmp) }
    }
    /** Only the single Android project job calls this at startup, before any session opens.
     * A killed process may have left its bounded staging file behind. */
    internal fun clearOldStages(root: File) {
        val dir = root.toPath().resolve(".fidelity-verified-stage")
        if (!Files.exists(dir, LinkOption.NOFOLLOW_LINKS)) return
        require(Files.isDirectory(dir, LinkOption.NOFOLLOW_LINKS))
        Files.newDirectoryStream(dir, "weight-*.partial").use { entries ->
            for (entry in entries) Files.deleteIfExists(entry)
        }
    }
    internal fun <T> verifiedSession(f: File, sha: String, limit: Int, opts: OrtSession.SessionOptions,
                                     checkCancelled: ()->Unit, body: (OrtSession)->T): T =
        withVerifiedFile(f,sha,limit,checkCancelled) { verified ->
            env.createSession(verified.absolutePath,opts).use { session ->
                // Known self-contained graphs. An open mapping remains valid after unlink.
                Files.delete(verified.toPath())
                checkCancelled()
                body(session)
            }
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
            verifiedSession(encoder,encoderSha,64*1024*1024,opts,checkCancelled) { enc ->
                verifiedSession(decoder,decoderSha,192*1024*1024,opts,checkCancelled) { dec ->
                    checkCancelled(); block(Graphs(enc, dec))
                }
            }
        }
    }
}
