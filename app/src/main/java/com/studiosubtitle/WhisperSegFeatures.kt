package com.studiosubtitle

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Whisper-base frontend for the 30 s, 16 kHz WhisperSeg ONNX model. */
internal object WhisperSegFeatures {
    const val samples = 480_000
    const val bins = 80
    const val frames = 3_000
    private const val fft = 400
    private const val half = fft / 2
    private const val hop = 160
    private const val stride = 25
    private const val radix = 16
    private val window = DoubleArray(fft) { 0.5 - 0.5 * cos(2 * PI * it / fft) }
    private val innerRe = Array(radix) { k -> DoubleArray(radix) { m -> cos(2 * PI * k * m / radix) } }
    private val innerIm = Array(radix) { k -> DoubleArray(radix) { m -> -sin(2 * PI * k * m / radix) } }
    private val outerRe = Array(half + 1) { k -> DoubleArray(stride) { r -> cos(2 * PI * k * r / fft) } }
    private val outerIm = Array(half + 1) { k -> DoubleArray(stride) { r -> -sin(2 * PI * k * r / fft) } }
    private val mel = buildMel()

    // Slaney mel scale and area-normalized triangles match WhisperFeatureExtractor.
    private fun buildMel(): Array<FloatArray> {
        val logStep = ln(6.4) / 27
        val high = 15 + ln(8.0) / logStep
        val hz = DoubleArray(bins + 2) { i ->
            val m = high * i / (bins + 1)
            if (m < 15) 200 * m / 3 else 1000 * kotlin.math.exp(logStep * (m - 15))
        }
        return Array(bins) { b ->
            val left = hz[b]
            val center = hz[b + 1]
            val right = hz[b + 2]
            FloatArray(half + 1) { f ->
                val x = f * 40.0
                (max(0.0, min((x - left) / (center - left), (right - x) / (right - center))) *
                    (2.0 / (right - left))).toFloat()
            }
        }
    }

    fun encode(audio: FloatArray, checkCancelled: () -> Unit = {}): FloatArray {
        require(audio.size <= samples)
        val out = FloatArray(bins * frames)
        val block = DoubleArray(fft)
        val tmpRe = DoubleArray(radix * stride)
        val tmpIm = DoubleArray(radix * stride)
        val power = FloatArray(half + 1)
        var peak = -10f
        for (frame in 0 until frames) {
            if (frame % 16 == 0) checkCancelled()
            val start = frame * hop - half
            var any = false
            for (n in 0 until fft) {
                val i = start + n
                val reflected = if (i < 0) -i else if (i >= samples) 2 * samples - i - 2 else i
                val value = if (reflected < audio.size) audio[reflected] else 0f
                any = any || value != 0f
                block[n] = window[n] * value
            }
            if (!any) {
                for (b in 0 until bins) out[b * frames + frame] = -10f
                continue
            }
            // 400-point DFT factored into 25 interleaved 16-point transforms.
            for (q in 0 until radix) {
                val qr = innerRe[q]
                val qi = innerIm[q]
                for (r in 0 until stride) {
                    var re = 0.0
                    var im = 0.0
                    for (m in 0 until radix) {
                        val v = block[r + stride * m]
                        re += v * qr[m]
                        im += v * qi[m]
                    }
                    tmpRe[q * stride + r] = re
                    tmpIm[q * stride + r] = im
                }
            }
            for (k in 0..half) {
                val base = (k % radix) * stride
                val kr = outerRe[k]
                val ki = outerIm[k]
                var re = 0.0
                var im = 0.0
                for (r in 0 until stride) {
                    val x = tmpRe[base + r]
                    val y = tmpIm[base + r]
                    re += x * kr[r] - y * ki[r]
                    im += x * ki[r] + y * kr[r]
                }
                power[k] = (re * re + im * im).toFloat()
            }
            for (b in 0 until bins) {
                val filter = mel[b]
                var sum = 0f
                for (k in power.indices) sum += filter[k] * power[k]
                val log = log10(max(1e-10f, sum))
                peak = max(peak, log)
                out[b * frames + frame] = log
            }
        }
        for (i in out.indices) out[i] = (max(out[i], peak - 8f) + 4f) / 4f
        return out
    }
}
