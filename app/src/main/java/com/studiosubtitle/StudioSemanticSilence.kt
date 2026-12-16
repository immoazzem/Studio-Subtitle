package com.studiosubtitle

import kotlin.math.abs
import kotlin.math.floor
import kotlin.math.round

/**
 * Silence refinement phase adapted from WhisperJAV 18d29a5,
 * whisperjav/vendor/semantic_audio_clustering.py, mods B/C.
 * This operates on extracted features, not PCM, and is not a scene detector.
 * Preserve upstream license and notices with distribution.
 */
internal class StudioSemanticSilence(
    private val times: DoubleArray,
    rawRms: DoubleArray,
    private val snapWindow: Double = 6.0,
    hopSec: Double = 0.032,
    private val checkCancelled: () -> Unit = {},
) {
    data class Pads(val startSec: Double, val endSec: Double)
    private val rms: DoubleArray
    val silenceFloor: Double
    private val padSafeWidth: Int

    init {
        require(times.isNotEmpty() && times.size == rawRms.size)
        require(snapWindow > 0 && snapWindow.isFinite() && hopSec > 0 && hopSec.isFinite())
        require(times.indices.all { times[it].isFinite() && (it == 0 || times[it] >= times[it - 1]) })
        require(rawRms.all { it.isFinite() && it >= 0 })
        val sorted = rawRms.sortedArray()
        val q = (sorted.size - 1) * 0.20
        val i = floor(q).toInt()
        val part = q - i
        val diff = sorted[minOf(i + 1, sorted.lastIndex)] - sorted[i]
        // np.percentile's linear interpolation chooses its stable endpoint.
        val pct = if (part < 0.5) sorted[i] + diff * part
            else sorted[minOf(i + 1, sorted.lastIndex)] - diff * (1 - part)
        silenceFloor = maxOf(pct, .001) * 1.5
        padSafeWidth = maxOf(2, round(.42 / hopSec).toInt())
        rms = DoubleArray(rawRms.size)
        val scratch = DoubleArray(5)
        for (f in rawRms.indices) {
            if (f % 1024 == 0) checkCancelled()
            for (j in 0..4) scratch[j] = rawRms[reflect(f + j - 2, rawRms.size)]
            scratch.sort()
            rms[f] = scratch[2]
        }
    }

    private fun reflect(i: Int, size: Int): Int {
        val n = Math.floorMod(i.toLong(), 2L * size)
        return (if (n < size) n else 2L * size - 1L - n).toInt()
    }

    private fun lowerBound(time: Double): Int {
        var lo = 0; var hi = times.size
        while (lo < hi) {
            val i = lo + (hi - lo) / 2
            if (times[i] < time) lo = i + 1 else hi = i
        }
        return lo
    }

    fun snap(boundaries: DoubleArray): DoubleArray {
        require(boundaries.size >= 2 && boundaries[0] == 0.0)
        require(boundaries.indices.all { boundaries[it].isFinite() &&
            (it == 0 || boundaries[it] >= boundaries[it - 1]) })
        val refined = mutableListOf(0.0)
        for (i in 1 until boundaries.lastIndex) {
            checkCancelled()
            val boundary = boundaries[i]
            val lo = lowerBound(boundary - snapWindow)
            val hi = lowerBound(boundary + snapWindow)
            if (hi <= lo) { refined += boundary; continue }
            val at = lowerBound(boundary)
            val selected = selectSilence(lo, hi, at)
                ?: selectSilence(lowerBound(boundary - 2 * snapWindow), lowerBound(boundary + 2 * snapWindow), at)
            if (selected != null) {
                refined += times[maxOf(selected.first, selected.last - 2)]
            } else {
                var least = lo
                for (f in lo + 1 until hi) if (rms[f] < rms[least]) least = f
                refined += times[least]
            }
        }
        refined += boundaries.last()
        return refined.distinct().sorted().toDoubleArray()
    }

    private fun selectSilence(lo: Int, hi: Int, at: Int): IntRange? {
        var bestSafe: IntRange? = null
        var best: IntRange? = null
        var safeDist = Int.MAX_VALUE
        var bestDist = Int.MAX_VALUE
        var bestWidth = -1
        var f = lo
        while (f < hi) {
            if (rms[f] > silenceFloor) { f++; continue }
            val start = f
            while (f < hi && rms[f] <= silenceFloor) f++
            val end = f - 1
            val distance = if (at in start..end) 0 else minOf(abs(at - start), abs(at - end))
            val width = f - start
            if (width >= padSafeWidth && distance < safeDist) {
                bestSafe = start..end
                safeDist = distance
            }
            if (width > bestWidth || (width == bestWidth && distance < bestDist)) {
                best = start..end
                bestWidth = width
                bestDist = distance
            }
        }
        return bestSafe ?: best
    }

    fun pads(startSec: Double, endSec: Double, isFirst: Boolean): Pads {
        require(startSec.isFinite() && endSec.isFinite() && startSec <= endSec)
        val atStart = lowerBound(startSec).coerceAtMost(times.lastIndex)
        var j = atStart
        while (j > 0 && rms[j - 1] <= silenceFloor) j--
        val atEnd = lowerBound(endSec).coerceAtMost(times.lastIndex)
        var k = atEnd
        while (k < times.lastIndex && rms[k + 1] <= silenceFloor) k++
        fun clamp(value: Double) = round(value.coerceIn(.05, .35) * 1000) / 1000
        return Pads(if (isFirst) 0.0 else clamp(times[atStart] - times[j]), clamp(times[k] - times[atEnd]))
    }
}
