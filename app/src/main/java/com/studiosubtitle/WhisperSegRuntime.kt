package com.studiosubtitle

import ai.onnxruntime.OnnxJavaType
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtException
import ai.onnxruntime.OrtSession
import ai.onnxruntime.TensorInfo
import android.util.Log
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.exp
import kotlinx.coroutines.suspendCancellableCoroutine

/** ONNX probabilities for the pinned WhisperSeg graph. Caller owns session lifetime. */
internal class WhisperSegRuntime private constructor(
    private val env: OrtEnvironment,
    private val session: OrtSession,
    private val inputName: String,
    private val outputName: String,
) : AutoCloseable {
    companion object {
        const val frameMillis = 20
        const val samplesPerFrame = 320
        const val outputFrames = 1_500
        private val inputShape = longArrayOf(1, 80, 3_000)
        private val outputShape = longArrayOf(1, 1_500)

        private fun shapeMatches(actual: TensorInfo?, shape: LongArray): Boolean =
            actual != null && actual.type == OnnxJavaType.FLOAT && actual.shape.size == shape.size &&
                shape.indices.all { i -> actual.shape[i] == shape[i] || actual.shape[i] < 0 }

        fun open(model: File, threads: Int): WhisperSegRuntime {
            require(model.isFile)
            val env = OrtEnvironment.getEnvironment()
            env.setTelemetry(false)
            val session = OrtSession.SessionOptions().use { options ->
                options.setIntraOpNumThreads(threads.coerceIn(1, 6))
                options.setInterOpNumThreads(1)
                env.createSession(model.absolutePath, options)
            }
            try {
                val input = session.inputInfo.entries.single()
                val output = session.outputInfo.entries.single()
                require(shapeMatches(input.value.info as? TensorInfo, inputShape)) { "Unexpected WhisperSeg input: ${input.value.info}" }
                require(shapeMatches(output.value.info as? TensorInfo, outputShape)) { "Unexpected WhisperSeg output: ${output.value.info}" }
                return WhisperSegRuntime(env, session, input.key, output.key)
            } catch (error: Throwable) {
                session.close()
                throw error
            }
        }
    }

    suspend fun probabilities(audio: FloatArray, checkCancelled: () -> Unit = {}): FloatArray {
        val features = WhisperSegFeatures.encode(audio, checkCancelled)
        checkCancelled()
        val logits = OnnxTensor.createTensor(env, FloatBuffer.wrap(features), inputShape).use { tensor ->
            runDetector(tensor)
        }
        checkCancelled()
        check(logits.all(Float::isFinite)) { "WhisperSeg returned invalid speech scores." }
        return FloatArray(logits.size) { i ->
            val x = logits[i]
            if (x < 0f) { val e = exp(x); e / (1f + e) }
            else 1f / (1f + exp(-x))
        }
    }

    /** Run on the existing IO worker. Stop asks ORT to terminate; Pause deliberately waits
     * for the following Kotlin checkpoint rather than claiming to park a running graph. */
    private suspend fun runDetector(tensor: OnnxTensor): FloatArray = suspendCancellableCoroutine { continuation ->
        val logits = try {
            OrtSession.RunOptions().use { options ->
                val lifetime = Any()
                var live = true
                continuation.invokeOnCancellation {
                    synchronized(lifetime) {
                        if (live) try {
                            options.setTerminate(true)
                        } catch (_: OrtException) {
                            // The cancelled worker will still discard the result at its boundary.
                            Log.w("StudioWhisperSeg", "Native termination unavailable; waiting for detector return.")
                        }
                    }
                }
                try {
                    if (!continuation.isActive) return@suspendCancellableCoroutine
                    session.run(mapOf(inputName to tensor), setOf(outputName), options).use { result ->
                        val out = result[0] as OnnxTensor
                        check(out.info.shape.contentEquals(outputShape)) { "Unexpected WhisperSeg runtime output shape." }
                        val values = out.floatBuffer
                        check(values.remaining() == outputFrames)
                        FloatArray(outputFrames).also { values.get(it) }
                    }
                } finally {
                    // A simultaneous Stop either finishes its setter here or observes a revoked handle.
                    // Only the worker closes RunOptions, results, input tensors and the session.
                    synchronized(lifetime) { live = false }
                }
            }
        } catch (e: Exception) {
            if (continuation.isActive) continuation.resumeWith(Result.failure(e))
            return@suspendCancellableCoroutine
        }
        continuation.resumeWith(Result.success(logits))
    }

    override fun close() = session.close()
}
