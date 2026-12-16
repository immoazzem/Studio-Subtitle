package com.studiosubtitle

import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.sqrt

/** Interval-only port of Auditok 0.5.2 (MIT, Mohamed El Amine SEHILI); see AUDITOK-LICENSE. */
internal object StudioAuditokTokenizer {
    private const val RATE = 16_000
    data class Config(
        val minDur: Double, val maxDur: Double, val maxSilence: Double, val threshold: Double,
        val analysisWindow: Double = .05, val strictMin: Boolean = false, val dropTrailing: Boolean = true,
        val leading: Double = 0.0, val trailing: Double? = null,
    )
    data class Bounds(val startSample: Long, val endSample: Long) {
        val startSec get() = startSample.toDouble() / RATE
        val endSec get() = endSample.toDouble() / RATE
    }
    data class Frames(val start: Long, val endExclusive: Long)

    class Stream(
        val minLength: Int, val maxLength: Int, val maxSilence: Int, val initMin: Int = 0,
        val initMaxSilence: Int = 0, val strict: Boolean = false, val dropTrailing: Boolean = false,
        val maxLeading: Int = 0, val trailing: Int? = null,
    ) {
        init { require(minLength in 1..maxLength && maxSilence < maxLength && initMin < maxLength && maxLeading >= 0) }
        private val tail = trailing ?: if (dropTrailing) 0 else null
        private val extends = tail != null && tail > maxSilence
        private enum class State { SILENCE, POSSIBLE_NOISE, NOISE, POSSIBLE_SILENCE, TRAILING }
        private var state = State.SILENCE
        private var len = 0
        private var silence = 0
        private var lead = 0
        private var initial = 0
        private var start = 0L
        private var current = -1L
        private var contiguous = false

        private fun retain(frames: Int = 1) { lead = minOf(maxLeading.toLong(),lead.toLong() + frames).toInt() }
        private fun begin() {
            initial = 1; silence = 0; start = current - lead; len = lead + 1; lead = 0
            state = if (initial >= initMin) State.NOISE else State.POSSIBLE_NOISE
        }
        private fun flush(truncated: Boolean = false): Frames? {
            if (!truncated && tail != null && silence > tail) {
                val trim = minOf(len, silence - tail)
                len -= trim
                retain(trim)
            }
            val out = if (len >= minLength || (len > 0 && !strict && contiguous)) Frames(start,start+len) else null
            contiguous = out != null && truncated
            if (contiguous) start = current + 1
            len = 0
            return out
        }

        fun feed(valid: Boolean): Frames? {
            current++
            when (state) {
                State.SILENCE -> if (valid) {
                    begin()
                    if (state == State.NOISE && len >= maxLength) return flush(true)
                } else retain()
                State.POSSIBLE_NOISE -> if (valid) {
                    silence = 0; initial++; len++
                    if (initial >= initMin) {
                        state = State.NOISE
                        if (len >= maxLength) return flush(true)
                    }
                } else {
                    silence++
                    if (silence > initMaxSilence || len + 1 >= maxLength) { len = 0; state = State.SILENCE }
                    else len++
                }
                State.NOISE -> if (valid) {
                    len++; if (len >= maxLength) return flush(true)
                } else if (maxSilence <= 0) {
                    if (extends) {
                        len++; silence = 1; state = State.TRAILING
                        if (len >= maxLength) { state = State.SILENCE; return flush() }
                    } else {
                        state = State.SILENCE
                        val result = flush(); retain(); return result
                    }
                } else {
                    silence = 1; len++; state = State.POSSIBLE_SILENCE
                    if (len == maxLength) return flush(true)
                }
                State.POSSIBLE_SILENCE -> if (valid) {
                    len++; silence = 0; state = State.NOISE
                    if (len >= maxLength) return flush(true)
                } else if (silence >= maxSilence) {
                    if (extends && silence < len) {
                        len++; silence++; state = State.TRAILING
                        if (silence >= tail!! || len >= maxLength) { state = State.SILENCE; return flush() }
                    } else {
                        state = State.SILENCE
                        if (silence < len) { val result = flush(); retain(); return result }
                        len = 0; silence = 0; retain()
                    }
                } else {
                    len++; silence++
                    if (len >= maxLength) return flush(true)
                }
                State.TRAILING -> if (valid) {
                    val result = flush(); begin(); return result
                } else {
                    len++; silence++
                    if (silence >= tail!! || len >= maxLength) { state = State.SILENCE; return flush() }
                }
            }
            return null
        }
        fun finish(): Frames? = if (state != State.SILENCE && state != State.POSSIBLE_NOISE && len > silence) flush() else null
    }

    fun energy(frame: ShortArray, from: Int = 0, length: Int = frame.size): Double {
        require(length > 0 && from >= 0 && length <= frame.size - from)
        var squares = 0L
        for (i in from until from + length) { val v = frame[i].toLong(); squares += v*v }
        return 20.0 * log10(maxOf(1e-10, sqrt(squares.toDouble() / length)))
    }

    fun split(sampleCount: Long, read: (Long, Int) -> ShortArray, config: Config,
              checkCancelled: () -> Unit = {}): List<Bounds> {
        require(sampleCount >= 0 && config.analysisWindow.isFinite() && config.threshold.isFinite())
        require(config.minDur.isFinite() && config.maxDur.isFinite() && config.maxSilence.isFinite())
        require(config.analysisWindow in (1.0 / RATE)..5.0)
        require(config.minDur > 0 && config.maxDur >= config.minDur && config.maxSilence in 0.0..<config.maxDur)
        val block = (config.analysisWindow * RATE).toInt()
        val actualWindow = block.toDouble() / RATE
        fun down(value: Double): Int {
            require(value >= 0 && value.isFinite() && value / actualWindow < Int.MAX_VALUE)
            return floor(value / actualWindow + 1e-10).toInt()
        }
        val min = ceil(config.minDur / actualWindow).toInt()
        val stream = Stream(min, down(config.maxDur), down(config.maxSilence), strict = config.strictMin,
            dropTrailing = config.dropTrailing, maxLeading = down(config.leading), trailing = config.trailing?.let(::down))
        val result = mutableListOf<Bounds>()
        fun collect(f: Frames) {
            val first = f.start * block
            val end = minOf(sampleCount, f.endExclusive * block)
            result += Bounds(first, end)
        }
        var pos = 0L
        val batch = block * maxOf(1, 102400 / block)
        while (pos < sampleCount) {
            checkCancelled()
            val size = minOf(sampleCount-pos, batch.toLong()).toInt()
            val pcm = read(pos, size)
            require(pcm.size == size)
            for (i in 0 until size step block) {
                checkCancelled()
                stream.feed(energy(pcm,i,minOf(block,size-i)) >= config.threshold)?.let(::collect)
            }
            pos += size
        }
        stream.finish()?.let(::collect)
        return result
    }
}
