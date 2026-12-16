package com.studiosubtitle

import kotlin.math.*

/**
 * Clean Android/JVM implementation of the pinned WhisperJAV Semantic extractor's
 * 36 rows for existing mono 16 kHz PCM only. Chroma is calibrated independently per block.
 * Frame layout: MFCC 0–12, delta 13–25, RMS 26, ZCR 27, spectral contrast 28–34, chroma standard deviation 35.
 */
internal object StudioSemanticFeatures {
    private const val RATE = 16_000
    const val BLOCK_SAMPLES = 60 * RATE
    private const val FFT = 2048
    private const val HOP = 512
    private const val MIN_SAMPLES = 10 * HOP
    private const val MELS = 128
    private const val COEFFS = 13

    data class Chunk(val times: DoubleArray, val rows: Array<DoubleArray>)
    private data class MelWeight(val startBin: Int, val values: DoubleArray)
    private val hann = DoubleArray(FFT) { 0.5 - 0.5 * cos(2 * PI * it / FFT) }
    private val reversed = IntArray(FFT) { Integer.reverse(it) ushr (32 - 11) }
    private val wCos = DoubleArray(FFT / 2) { cos(-2 * PI * it / FFT) }
    private val wSin = DoubleArray(FFT / 2) { sin(-2 * PI * it / FFT) }
    private val dct = Array(COEFFS) { k ->
        DoubleArray(MELS) { m -> cos(PI * k * (m + .5) / MELS) * sqrt((if (k == 0) 1.0 else 2.0) / MELS) }
    }
    private data class ContrastBand(val start: Int, val length: Int, val quantile: Int)
    private val contrastBands = Array(7) { band ->
        val low = if (band == 0) 0.0 else 200.0 * (1 shl (band - 1))
        val high = 200.0 * (1 shl band)
        val start = ceil(low * FFT / RATE).toInt() - if (band == 0) 0 else 1
        val stop = if (band == 6) FFT / 2 else floor(high * FFT / RATE).toInt()
        val inclusive = stop - start + 1
        ContrastBand(start, inclusive - if (band == 6) 0 else 1,
            maxOf(1, round(inclusive * .02).toInt()))
    }

    private val filters: Array<MelWeight> by lazy {
        val logStep = ln(6.4) / 27.0
        val maxMel = 15.0 + ln(8.0) / logStep
        val centers = DoubleArray(MELS + 2) { i ->
            val m = maxMel * i / (MELS + 1)
            if (m < 15.0) m * (200.0 / 3) else 1000 * exp(logStep * (m - 15.0))
        }
        Array(MELS) { i ->
            val lower = centers[i]
            val center = centers[i + 1]
            val upper = centers[i + 2]
            val start = maxOf(0, floor(lower * FFT / RATE).toInt())
            val end = minOf(FFT / 2, ceil(upper * FFT / RATE).toInt())
            val weights = DoubleArray(end - start + 1) { j ->
                val hz = (start + j).toDouble() * RATE / FFT
                val tri = maxOf(0.0, minOf((hz - lower) / (center - lower), (upper - hz) / (upper - center)))
                // librosa's mel matrix rounds weights to float32, then in-place normalizes.
                (tri.toFloat().toDouble() * (2.0 / (upper - lower))).toFloat().toDouble()
            }
            MelWeight(start, weights)
        }
    }
    private fun fft(real: DoubleArray, imag: DoubleArray) {
        for (i in 0 until FFT) if (reversed[i] > i) {
            val x = real[i]
            real[i] = real[reversed[i]]
            real[reversed[i]] = x
        }
        var len = 2
        while (len <= FFT) {
            val half = len / 2
            for (a in 0 until FFT step len) {
                for (j in 0 until half) {
                    val tw = j * (FFT / len)
                    val b = a + j + half
                    val c = a + j
                    val x = real[b] * wCos[tw] - imag[b] * wSin[tw]
                    val y = real[b] * wSin[tw] + imag[b] * wCos[tw]
                    real[b] = real[c] - x; imag[b] = imag[c] - y
                    real[c] += x; imag[c] += y
                }
            }
            len *= 2
        }
    }

    /** Pass one original sf.blocks-equivalent block, unpadded, with exact source offset. */
    fun extract(pcm: FloatArray, startSample: Long, checkCancelled: () -> Unit = {}): Chunk {
        require(pcm.size in 1..BLOCK_SAMPLES && startSample >= 0 && startSample % BLOCK_SAMPLES == 0L)
        require(pcm.all(Float::isFinite))
        val size = maxOf(pcm.size, MIN_SAMPLES)
        val n = 1 + size / HOP
        val rows = Array(36) { DoubleArray(n) }
        val times = DoubleArray(n) { startSample.toDouble() / RATE + it * (HOP.toDouble() / RATE) }
        val db = Array(n) { DoubleArray(MELS) }
        val real = DoubleArray(FFT)
        val imag = DoubleArray(FFT)
        val spectra = Array(n) { DoubleArray(FFT / 2 + 1) }
        fun sample(i: Int): Double = if (i in pcm.indices) pcm[i].toDouble() else 0.0
        val peaks = Array(7) { DoubleArray(n) }
        val valleys = Array(7) { DoubleArray(n) }
        val bandBuffer = Array(7) { DoubleArray(contrastBands[it].length) }
        var peakMaxDb = Double.NEGATIVE_INFINITY
        var valleyMaxDb = Double.NEGATIVE_INFINITY
        var maxDb = Double.NEGATIVE_INFINITY
        for (f in 0 until n) {
            if (f % 16 == 0) checkCancelled()
            val begin = f * HOP - FFT / 2
            var sum = 0.0
            var crossings = 0
            var prevNeg = false
            for (j in 0 until FFT) {
                val i = begin + j
                val x = sample(i)
                val z = sample(i.coerceIn(0, size - 1))
                val neg = z < -1e-10
                if (j != 0 && neg != prevNeg) crossings++
                prevNeg = neg
                sum += x * x
                real[j] = x * hann[j]
            }
            rows[26][f] = sqrt(sum / FFT)
            rows[27][f] = crossings.toDouble() / FFT
            imag.fill(0.0)
            fft(real, imag)
            val power = spectra[f]
            for (i in power.indices) power[i] = real[i] * real[i] + imag[i] * imag[i]
            for ((b, band) in contrastBands.withIndex()) {
                val values = bandBuffer[b]
                for (j in values.indices) values[j] = sqrt(power[band.start + j])
                values.sort()
                var low = 0.0
                var high = 0.0
                for (j in 0 until band.quantile) {
                    low += values[j]
                    high += values[values.size - band.quantile + j]
                }
                valleys[b][f] = 10.0 * log10(maxOf(1e-10, low / band.quantile))
                peaks[b][f] = 10.0 * log10(maxOf(1e-10, high / band.quantile))
                peakMaxDb = maxOf(peakMaxDb, peaks[b][f])
                valleyMaxDb = maxOf(valleyMaxDb, valleys[b][f])
            }
            for (m in 0 until MELS) {
                val band = filters[m]
                var energy = 0.0
                for (j in band.values.indices) energy += power[band.startBin + j] * band.values[j]
                val value = 10.0 * log10(maxOf(1e-10, energy))
                db[f][m] = value
                maxDb = maxOf(maxDb, value)
            }
        }
        for (f in 0 until n) {
            if (f % 128 == 0) checkCancelled()
            for (b in 0..6) {
                rows[28 + b][f] = maxOf(peaks[b][f], peakMaxDb - 80.0) -
                    maxOf(valleys[b][f], valleyMaxDb - 80.0)
            }
            for (k in 0 until COEFFS) {
                var v = 0.0
                for (m in 0 until MELS) v += maxOf(db[f][m], maxDb - 80.0) * dct[k][m]
                rows[k][f] = v
            }
        }
        for (k in 0 until COEFFS) for (f in 0 until n) {
            // scipy savgol_filter(width=9, polyorder=1, deriv=1, mode="interp").
            val left = (f - 4).coerceIn(0, n - 9)
            var slope = 0.0
            for (j in 0..8) slope += (j - 4) * rows[k][left + j]
            rows[k + COEFFS][f] = slope / 60.0
        }
        extractChromaStd(spectra, rows[35], checkCancelled)
        return Chunk(times, rows)
    }
    private data class Peak(val frequency: Double, val magnitude: Double)

    private fun extractChromaStd(spectra: Array<DoubleArray>, out: DoubleArray, checkCancelled: () -> Unit) {
        // chroma_stft estimates tuning from the power spectrogram, not |STFT|.
        val candidates = mutableListOf<Peak>()
        for ((i, s) in spectra.withIndex()) {
            if (i % 32 == 0) checkCancelled()
            val threshold = s.max() * .1
            val low = ceil(150.0 * FFT / RATE).toInt()
            val high = ceil(4000.0 * FFT / RATE).toInt()
            for (f in low until high) {
                val y = s[f]
                if (y <= threshold || y <= s[f - 1] || y < s[f + 1]) continue
                val a = s[f + 1] + s[f - 1] - 2 * y
                val b = (s[f + 1] - s[f - 1]) / 2
                val shift = if (abs(b) >= abs(a)) 0.0 else -b / a
                candidates += Peak((f + shift) * RATE / FFT, y + .5 * b * shift)
            }
        }
        var tuning = 0.0
        if (candidates.isNotEmpty()) {
            val mags = DoubleArray(candidates.size) { candidates[it].magnitude }
            mags.sort()
            val med = (mags[mags.size / 2] + mags[(mags.size - 1) / 2]) / 2
            val hist = IntArray(100)
            val edges = DoubleArray(101) { -.5 + it * .01 }
            for (peak in candidates) if (peak.magnitude >= med) {
                val loc = 12 * log2(peak.frequency / 27.5)
                var residue = loc - floor(loc)
                if (residue >= .5) residue -= 1.0
                var idx = edges.binarySearch(residue)
                if (idx < 0) idx = -idx - 2
                hist[idx.coerceIn(0, 99)]++
            }
            tuning = edges[hist.indices.maxBy { hist[it] }]
        }
        val tunedA0 = 27.5 * 2.0.pow(tuning / 12.0)
        val bins = DoubleArray(FFT / 2 + 2)
        for (f in 1 until bins.size) bins[f] = 12 * log2((f.toDouble() * RATE / FFT) / tunedA0)
        bins[0] = bins[1] - 18
        val filter = Array(12) { DoubleArray(FFT / 2 + 1) }
        val weights = DoubleArray(12)
        for (f in filter[0].indices) {
            val width = maxOf(bins[f + 1] - bins[f], 1.0)
            var square = 0.0
            for (c in 0..11) {
                val d = (bins[f] - c + 6.0 + 120.0) % 12.0 - 6.0
                val v = 2 * d / width
                weights[c] = exp(-.5 * v * v)
                square += weights[c] * weights[c]
            }
            val x = (bins[f] / 12.0 - 5.0) / 2.0
            val octave = exp(-.5 * x * x)
            val length = sqrt(square)
            for (c in 0..11) {
                filter[c][f] = ((weights[(c + 3) % 12] / length) * octave).toFloat().toDouble()
            }
        }
        val values = DoubleArray(12)
        for ((i, spectrum) in spectra.withIndex()) {
            if (i % 32 == 0) checkCancelled()
            for (c in 0..11) {
                var t = 0.0
                for (f in spectrum.indices) t += filter[c][f] * spectrum[f]
                values[c] = t
            }
            val peak = values.max()
            if (peak == 0.0) continue
            val mean = values.sum() / peak / 12.0
            var err = 0.0
            for (v in values) {
                val d = v / peak - mean
                err += d * d
            }
            out[i] = sqrt(err / 12)
        }
    }

}
