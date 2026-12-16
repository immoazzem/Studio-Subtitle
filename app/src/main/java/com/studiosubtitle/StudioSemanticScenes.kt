package com.studiosubtitle

import java.io.File
import kotlin.math.sqrt

/** Bounded scene detection core for pinned WhisperJAV Semantic, existing mono 16 kHz PCM only. */
internal object StudioSemanticScenes {
    data class Scene(val startSec: Double, val endSec: Double, val durationSec: Double,
                     val startPadSec: Double, val endPadSec: Double)
    private data class Span(val start: Double, val end: Double, val duration: Double, val vec: DoubleArray)
    private const val RATE = 16000
    private const val BLOCK = StudioSemanticFeatures.BLOCK_SAMPLES

    fun detect(
        samples: Long,
        read: (start: Long, count: Int) -> FloatArray,
        minimum: Double = 20.0,
        maximum: Double = 420.0,
        checkCancelled: () -> Unit = {},
        cacheDir: File? = null,
    ): List<Scene> {
        require(samples > 0)
        require(minimum.isFinite() && maximum.isFinite() && minimum > 0 && maximum >= minimum)
        val frames = framesFor(samples)
        val points = (frames - 1) / 15 + 1
        val limit = if (cacheDir == null) StudioSemanticWard.MAX_POINTS else WardTileCache.MAX_POINTS
        check(points <= limit) {
            "This audio exceeds the exact Semantic limit. Split it or choose fixed windows."
        }
        checkCancelled()
        if (points > StudioSemanticWard.MAX_POINTS) WardTileCache.requireSpace(checkNotNull(cacheDir), points.toInt())
        val rows = Array(36) { DoubleArray(frames.toInt()) }
        val times = DoubleArray(frames.toInt())
        var offset = 0
        var start = 0L
        while (start < samples) {
            checkCancelled()
            val count = minOf(BLOCK.toLong(), samples - start).toInt()
            val pcm = read(start, count)
            check(pcm.size == count) { "Incomplete Semantic audio block." }
            val chunk = StudioSemanticFeatures.extract(pcm, start, checkCancelled)
            chunk.times.copyInto(times, offset)
            for (row in rows.indices) chunk.rows[row].copyInto(rows[row], offset)
            offset += chunk.times.size
            start += count
        }
        val duration = samples.toDouble() / RATE
        val raw = StudioSemanticWard.group(rows, times, duration, checkCancelled = checkCancelled, cacheDir = cacheDir)
        val silence = StudioSemanticSilence(times, rows[26], checkCancelled = checkCancelled)
        val refined = silence.snap(raw.boundaries)
        return stitch(rows, times, refined, duration, minimum, maximum, checkCancelled).mapIndexed { i, span ->
            checkCancelled()
            val pad = silence.pads(span.start, span.end, i == 0)
            Scene(span.start, span.end, span.duration, pad.startSec, pad.endSec)
        }
    }

    internal fun pointsFor(samples: Long): Long {
        require(samples > 0)
        return (framesFor(samples) - 1) / 15 + 1
    }

    private fun framesFor(samples: Long): Long {
        val tail = samples % BLOCK
        return samples / BLOCK * (BLOCK / 512 + 1) +
            if (tail == 0L) 0L else maxOf(5120L, tail) / 512 + 1
    }

    private fun stitch(rows: Array<DoubleArray>, times: DoubleArray, boundaries: DoubleArray,
                       duration: Double, min: Double, max: Double,
                       check: () -> Unit): List<Span> {
        fun lower(time: Double): Int {
            var lo = 0
            var hi = times.size
            while (lo < hi) {
                val mid = lo + (hi - lo) / 2
                if (times[mid] < time) lo = mid + 1 else hi = mid
            }
            return lo
        }
        fun merge(left: Span, right: Span, keepLeftVector: Boolean = false): Span {
            val total = left.duration + right.duration
            val vec = if (keepLeftVector) left.vec else DoubleArray(rows.size) {
                (left.vec[it] * left.duration + right.vec[it] * right.duration) / total
            }
            return Span(left.start, right.end, total, vec)
        }
        fun normalized(a: DoubleArray): Double {
            val norm = sqrt(a.sumOf { it * it })
            return if (norm < 10 * Math.ulp(1.0)) 1.0 else norm
        }
        fun similarity(a: DoubleArray, b: DoubleArray): Double {
            val na = normalized(a)
            val nb = normalized(b)
            return a.indices.sumOf { (a[it] / na) * (b[it] / nb) }
        }
        val pieces = mutableListOf<Span>()
        for (i in 0 until boundaries.lastIndex) {
            check()
            val left = lower(boundaries[i])
            val right = lower(boundaries[i + 1])
            if (right <= left) continue
            pieces += Span(boundaries[i], boundaries[i + 1], boundaries[i + 1] - boundaries[i],
                DoubleArray(rows.size) { r ->
                    var sum = 0.0
                    for (f in left until right) sum += rows[r][f]
                    sum / (right - left)
                })
        }
        var changed = true
        while (changed) {
            changed = false
            var i = 0
            while (i < pieces.size) {
                check()
                val center = pieces[i]
                if (center.duration >= min) { i++; continue }
                val left = pieces.getOrNull(i - 1)
                val right = pieces.getOrNull(i + 1)
                val leftFits = left != null && left.duration + center.duration <= max
                val rightFits = right != null && right.duration + center.duration <= max
                when {
                    leftFits && (!rightFits || similarity(center.vec, left!!.vec) >= similarity(center.vec, right!!.vec)) -> {
                        pieces[i - 1] = merge(left!!, center)
                        pieces.removeAt(i)
                        changed = true
                    }
                    rightFits -> {
                        pieces[i + 1] = merge(center, right!!)
                        pieces.removeAt(i)
                        changed = true
                    }
                    else -> i++
                }
            }
        }
        val forced = mutableListOf<Span>()
        var current = pieces.firstOrNull()
        for (next in pieces.drop(1)) {
            check()
            val c = checkNotNull(current)
            if (c.duration < min) current = merge(c, next)
            else { forced += c; current = next }
        }
        if (current != null) {
            if (current.duration < min && forced.isNotEmpty()) {
                current = merge(forced.removeAt(forced.lastIndex), current, keepLeftVector = true)
            }
            forced += current
        }

        fun gap(a: Double, b: Double) = Span(a, b, b - a, DoubleArray(rows.size))
        val covered = mutableListOf<Span>()
        if (forced.isEmpty()) return listOf(gap(0.0, duration))
        if (forced[0].start > .001) covered += gap(0.0, forced[0].start)
        covered += forced[0]
        for (span in forced.drop(1)) {
            check()
            val end = covered.last().end
            if (span.start - end > .001) covered += gap(end, span.start)
            covered += if (end > span.start) span.copy(start = end, duration = span.end - end) else span
        }
        val last = covered.last()
        if (last.end < duration - .001) covered += gap(last.end, duration)
        else if (last.end > duration) covered[covered.lastIndex] = last.copy(end = duration, duration = duration - last.start)
        return covered
    }
}
