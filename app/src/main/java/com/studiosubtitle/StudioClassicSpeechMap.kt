package com.studiosubtitle

import java.math.BigDecimal
import java.math.RoundingMode

/** Bounded, non-materialized view of concatenated speech ranges on a 16 kHz timeline. */
internal class StudioClassicSpeechMap(spans: List<Span>, sourceSamples: Long) {
    data class Span(val start: Long, val end: Long)
    private val ranges = spans.toList()
    private val ends = LongArray(ranges.size)
    private val silence = LongArray(ranges.size)
    val samples: Long

    init {
        require(sourceSamples >= 0)
        var end = 0L
        var total = 0L
        ranges.forEachIndexed { i, span ->
            require(span.start >= end && span.end > span.start && span.end <= sourceSamples)
            silence[i] = span.start - total
            total = Math.addExact(total, span.end - span.start)
            ends[i] = total
            end = span.end
        }
        samples = total
    }

    private fun chunk(sample: Long, isEnd: Boolean): Int {
        val found = ends.binarySearch(sample)
        return if (found >= 0) {
            if (isEnd) found else minOf(found + 1, ranges.lastIndex)
        } else minOf(-found - 1, ranges.lastIndex)
    }

    /** Strict sample domain: starts are exclusive at total length, ends are inclusive. */
    fun originalSample(sample: Long, isEnd: Boolean): Long {
        require(ranges.isNotEmpty() && sample >= 0 && (sample < samples || isEnd && sample == samples))
        return Math.addExact(sample, silence[chunk(sample, isEnd)])
    }

    /** Separate pinned Faster-Whisper float/round behavior; does not round sample-domain I/O. */
    fun upstreamSeconds(seconds: Double, isEnd: Boolean): Double {
        require(ranges.isNotEmpty() && seconds.isFinite() && seconds >= 0 && seconds <= samples / 16000.0)
        val sample = (seconds * 16000.0).toLong()
        return originalSecondsAtChunk(seconds, chunk(sample, isEnd))
    }

    /** Pinned restore_speech_timestamps word policy: both endpoints use the midpoint chunk.
     * A word straddling a compacted silence boundary must not absorb that silence.
     * This preserves the desktop timing rule; callers must separately validate source bounds.
     */
    fun upstreamWordSeconds(startSeconds: Double, endSeconds: Double): Pair<Double, Double> {
        require(ranges.isNotEmpty() && startSeconds.isFinite() && endSeconds.isFinite() &&
            startSeconds >= 0 && endSeconds >= startSeconds && endSeconds <= samples / 16000.0)
        val midpoint = (startSeconds + endSeconds) / 2
        val index = chunk((midpoint * 16000.0).toLong(), false)
        return originalSecondsAtChunk(startSeconds, index) to originalSecondsAtChunk(endSeconds, index)
    }

    private fun originalSecondsAtChunk(seconds: Double, index: Int): Double {
        val raw = silence[index] / 16000.0 + seconds
        return BigDecimal(raw).setScale(2, RoundingMode.HALF_EVEN).toDouble()
    }

    fun read(
        start: Long,
        count: Int,
        source: (Long, Int) -> FloatArray,
        checkCancelled: () -> Unit = {},
    ): FloatArray {
        checkCancelled()
        require(count in 0..480_000 && start in 0..samples && count.toLong() <= samples - start)
        val result = FloatArray(count)
        var done = 0
        var i = if (count == 0) 0 else chunk(start, false)
        while (done < count) {
            checkCancelled()
            val at = start + done
            var last = i
            // Consecutive source ranges have the same offset; read them as one slice.
            while (last < ranges.lastIndex && ends[last] < start + count && silence[last + 1] == silence[i]) {
                checkCancelled()
                last++
            }
            val take = minOf((count - done).toLong(), ends[last] - at).toInt()
            val part = source(Math.addExact(at, silence[i]), take)
            check(part.size == take) { "Incomplete classic speech source read." }
            part.copyInto(result, done)
            done += take
            i = last + 1
        }
        checkCancelled()
        return result
    }
}

