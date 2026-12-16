package com.studiosubtitle

/** Streaming state machine for Faster-Whisper ed9a06c get_speech_timestamps at 16 kHz. */
internal class StudioSileroV6Spans(
    private val samples: Long,
    options: Options = Options(),
    private val checkCancelled: () -> Unit = {},
    private val emit: (Span) -> Unit,
) {
    data class Span(val start: Long, val end: Long)
    data class Options(
        val threshold: Double = 0.5,
        val negThreshold: Double? = null,
        val minSpeechMs: Int = 0,
        val maxSpeechSeconds: Double = Double.POSITIVE_INFINITY,
        val minSilenceMs: Int = 2000,
        val padMs: Int = 400,
        val minSilenceAtMaxMs: Int = 98,
        val longestSilenceAtMax: Boolean = true,
    )
    private val threshold = options.threshold.toFloat()
    private val negative = (options.negThreshold ?: maxOf(options.threshold - .15, .01)).toFloat()
    private val minSpeech = options.minSpeechMs * 16L
    private val pad = options.padMs * 16L
    private val maxSpeech = 16000 * options.maxSpeechSeconds - 512 - 2 * pad
    private val minSilence = options.minSilenceMs * 16L
    private val minAtMax = options.minSilenceAtMaxMs * 16L
    private val longest = options.longestSilenceAtMax
    private val expected = samples / 512 + 1 // includes the pinned sentinel row
    private var frames = 0L
    private var start: Long? = null
    private var tempEnd = 0L
    private var prevEnd = 0L
    private var nextStart = 0L
    // The oracle keeps every candidate and selects the first max. Retain that one only.
    private var bestStart = 0L
    private var bestDuration = 0L
    // Need exactly one future emitted speech to distribute adjacent padding.
    private var pending: Span? = null
    private var finished = false

    init {
        require(samples in 0..Long.MAX_VALUE / 4)
        require(options.threshold in 0.0..1.0 && (options.negThreshold == null || options.negThreshold in 0.0..1.0))
        require(options.minSpeechMs >= 0 && options.maxSpeechSeconds > 0 &&
            options.minSilenceMs >= 0 && options.padMs >= 0 && options.minSilenceAtMaxMs >= 0)
    }

    fun accept(probabilities: FloatArray) {
        check(!finished && probabilities.size.toLong() <= expected - frames)
        for (p in probabilities) {
            checkCancelled()
            require(p in 0f..1f)
            step(p, frames * 512)
            frames++
        }
    }

    fun finish() {
        checkCancelled()
        check(!finished && frames == expected) { "Silero probability stream is incomplete." }
        finished = true
        start?.let { if (samples - it > minSpeech) append(it, samples) }
        pending?.let { emit(it.copy(end = minOf(samples, it.end + pad))) }
        pending = null
    }

    private fun resetEnd() {
        prevEnd = 0
        nextStart = 0
        tempEnd = 0
        bestStart = 0
        bestDuration = 0
    }

    private fun append(start: Long, end: Long) {
        val old = pending
        if (old == null) {
            pending = Span(maxOf(0, start - pad), end)
        } else {
            val gap = start - old.end
            if (gap < 2 * pad) {
                val half = Math.floorDiv(gap, 2L)
                emit(old.copy(end = old.end + half))
                pending = Span(maxOf(0, start - half), end)
            } else {
                emit(old.copy(end = minOf(samples, old.end + pad)))
                pending = Span(maxOf(0, start - pad), end)
            }
        }
    }

    private fun step(p: Float, at: Long) {
        if (p >= threshold && tempEnd != 0L) {
            val dur = at - tempEnd
            if (dur > minAtMax && dur > bestDuration) {
                bestStart = tempEnd
                bestDuration = dur
            }
            tempEnd = 0
            if (nextStart < prevEnd) nextStart = at
        }
        val initial = start
        if (p >= threshold && initial == null) {
            start = at
            return
        }
        if (initial != null && at - initial > maxSpeech) {
            if (longest && bestDuration != 0L) {
                append(initial, bestStart)
                // Upstream uses bestStart + bestDuration < bestStart + at.
                start = if (bestDuration < at) bestStart + bestDuration else null
                resetEnd()
            } else if (prevEnd != 0L) {
                append(initial, prevEnd)
                start = if (nextStart < prevEnd) null else nextStart
                resetEnd()
            } else {
                append(initial, at)
                start = null
                resetEnd()
                return
            }
        }
        val current = start
        if (p < negative && current != null) {
            if (tempEnd == 0L) tempEnd = at
            val dur = at - tempEnd
            if (!longest && dur > minAtMax) prevEnd = tempEnd
            if (dur >= minSilence) {
                if (tempEnd - current > minSpeech) append(current, tempEnd)
                start = null
                resetEnd()
            }
        }
    }
}
