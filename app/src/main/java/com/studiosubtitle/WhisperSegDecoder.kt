package com.studiosubtitle

import kotlin.math.ceil
import kotlin.math.round

/** Frame decoder adapted from WhisperJAV's WhisperSeg backend (see upstream notice). */
internal object WhisperSegDecoder {
    private const val frameMs = 20
    private const val samplesPerFrame = 320

    data class Settings(
        val threshold: Float,
        val minSpeechMs: Int,
        val silenceMs: Int,
        val maxSpeechMs: Int,
        val startPadMs: Int,
        val endPadMs: Int,
        val negThreshold: Float? = null,
        val speechStartThreshold: Float? = null,
        val dipSearchFrom: Double = 0.6,
        val dipAcceptAny: Boolean = false,
        val offline: Boolean = false,
        val growFloor: Float = 0.15f,
        val gapMergeMs: Int = 350,
        val splitSmoothMs: Int = 120,
    ) {
        init {
            require(threshold in 0f..1f && growFloor in 0f..1f)
            require(negThreshold == null || negThreshold in 0f..1f)
            require(minSpeechMs >= 0 && silenceMs >= 0 && maxSpeechMs >= frameMs)
            require(startPadMs >= 0 && endPadMs >= 0 && gapMergeMs >= 0 && splitSmoothMs >= 0)
            require(dipSearchFrom in 0.0..1.0 && dipSearchFrom < 1)
        }
    }
    data class Segment(val start: Long, val end: Long, val speechStart: Long?)
    private data class Frames(var start: Int, var end: Int, val speechStart: Int? = null)

    fun segments(p: FloatArray, sampleCount: Long, s: Settings): List<Segment> {
        require(sampleCount >= 0 && sampleCount <= p.size.toLong() * samplesPerFrame)
        check(p.all { it.isFinite() && it in 0f..1f })
        val spans = if (s.offline) offline(p, s) else hysteresis(p, s)
        return spans.mapIndexedNotNull { idx, span ->
            val minStart = if (idx == 0) 0 else spans[idx - 1].end
            span.start = maxOf(minStart, span.start - s.startPadMs / frameMs)
            val maxEnd = if (idx + 1 == spans.size) p.size else spans[idx + 1].start
            span.end = minOf(maxEnd, span.end + s.endPadMs / frameMs)
            val start = span.start.toLong() * samplesPerFrame
            val end = minOf(sampleCount, span.end.toLong() * samplesPerFrame)
            if (end <= start) null else Segment(start, end,
                span.speechStart?.let { minOf(end, it.toLong() * samplesPerFrame) })
        }
    }

    private fun asFrames(p: FloatArray, start: Int, end: Int, threshold: Float?): Frames {
        val refined = if (threshold == null) null else (start until end).firstOrNull { p[it] >= threshold }
        return Frames(start, end, refined)
    }

    private fun hysteresis(p: FloatArray, s: Settings): List<Frames> {
        val out = mutableListOf<Frames>()
        val neg = s.negThreshold ?: maxOf(s.threshold - 0.15f, 0.01f)
        val minSpeech = (s.minSpeechMs / frameMs).coerceAtLeast(1)
        val minSilence = (s.silenceMs / frameMs).coerceAtLeast(1)
        val maxSpeech = s.maxSpeechMs / frameMs
        var start = -1
        var pendingEnd = -1
        for (i in p.indices) {
            val x = p[i]
            if (start < 0) {
                if (x >= s.threshold) start = i
                continue
            }
            if (i - start > maxSpeech) {
                val windowStart = start + (maxSpeech * s.dipSearchFrom).toInt()
                val windowEnd = start + maxSpeech
                var sum = 0f
                var argMin = windowStart
                for (j in windowStart until windowEnd) {
                    sum += p[j]
                    if (p[j] < p[argMin]) argMin = j
                }
                val mean = sum / (windowEnd - windowStart)
                val end = if (s.dipAcceptAny || p[argMin] < mean * 0.85) argMin else windowEnd
                out += asFrames(p, start, end, s.speechStartThreshold)
                start = end
                pendingEnd = -1
                continue
            }
            if (x < neg) {
                if (pendingEnd < 0) pendingEnd = i
                if (i - pendingEnd >= minSilence) {
                    if (pendingEnd - start >= minSpeech) out += asFrames(p, start, pendingEnd, s.speechStartThreshold)
                    start = -1
                    pendingEnd = -1
                }
            } else if (x >= s.threshold) {
                pendingEnd = -1
            }
        }
        if (start >= 0 && p.size - start >= minSpeech) out += asFrames(p, start, p.size, s.speechStartThreshold)
        return out
    }

    private fun offline(p: FloatArray, s: Settings): List<Frames> {
        val floor = minOf(s.threshold, s.growFloor)
        val gap = (s.gapMergeMs / frameMs).coerceAtLeast(1)
        val minSpeech = (s.minSpeechMs / frameMs).coerceAtLeast(1)
        val maxSpeech = s.maxSpeechMs / frameMs
        val smooth = (s.splitSmoothMs / frameMs).coerceAtLeast(1)
        val merged = mutableListOf<Frames>()
        var i = 0
        while (i < p.size) {
            if (p[i] < floor) { i++; continue }
            val start = i
            var seeded = false
            while (i < p.size && p[i] >= floor) {
                if (p[i] >= s.threshold) seeded = true
                i++
            }
            if (!seeded) continue
            val last = merged.lastOrNull()
            if (last != null && start - last.end < gap) last.end = i else merged += Frames(start, i)
        }
        val out = mutableListOf<Frames>()
        fun add(start: Int, end: Int) { if (start < end) out += asFrames(p, start, end, s.speechStartThreshold) }
        for ((start, end) in merged) {
            val length = end - start
            if (length < minSpeech) continue
            if (length <= maxSpeech) { add(start, end); continue }
            val width = minOf(smooth, length)
            val left = width / 2
            val y = FloatArray(length) { j ->
                var sum = 0f
                for (k in maxOf(0, j - left)..minOf(length - 1, j - left + width - 1)) sum += p[start + k] / width
                sum
            }
            val minima = (1 until length - 1).filter { j -> y[j] <= y[j - 1] && y[j] <= y[j + 1] }
            var prev = 0
            while (length - prev > maxSpeech) {
                val candidates = minima.filter { it >= prev + 600 / frameMs && it < prev + maxSpeech }
                val lowest = candidates.minOfOrNull { y[it] } ?: break
                val best = candidates.last { y[it] <= lowest + 0.02 }
                add(start + prev, start + best)
                prev = best
            }
            val remaining = length - prev
            val parts = ceil(remaining.toDouble() / maxSpeech).toInt()
            for (k in 0 until parts) {
                val a = prev + round(k * remaining.toDouble() / parts).toInt()
                val b = prev + round((k + 1) * remaining.toDouble() / parts).toInt()
                add(start + a, start + b)
            }
        }
        return out
    }
}
