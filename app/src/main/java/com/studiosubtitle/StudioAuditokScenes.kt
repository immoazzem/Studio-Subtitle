package com.studiosubtitle

import kotlin.math.ceil
import kotlin.math.min

/**
 * Bounded adapter for the two-pass Auditok scene wrapper in WhisperJAV v1.10.4:
 * auditok_backend.py + join_short_scenes/brute_force_split. Chronos defaults only:
 * no DSP or extra model. Work in seconds until converting the final scene to PCM.
 */
internal object StudioAuditokScenes {
    data class Times(val start: Double, val end: Double)
    data class Pass(val minimum: Double, val maximum: Double, val silence: Double, val energy: Int)
    data class Result(val coarse: Int, val fine: Int, val fixed: Int, val ranges: List<SampleSpan>)

    private const val RATE = 16_000
    private const val MINIMUM = 12.0
    private const val MAXIMUM = 48.0
    private const val MAX_PIECES = 12_000

    fun detectPcm(
        total: Long, read: (Long, Int) -> ShortArray, checkCancelled: () -> Unit = {},
        onRead: (Long, Pass) -> Unit = { _, _ -> },
    ): Result = detect(total, { from, until, pass ->
        StudioAuditokTokenizer.split(until - from, { start, count ->
            onRead(from + start, pass)
            read(from + start, count)
        }, StudioAuditokTokenizer.Config(pass.minimum, pass.maximum, pass.silence, pass.energy.toDouble()),
            checkCancelled = checkCancelled).map {
            // Auditok's AudioRegion uses frame * .05, then adds actual token
            // duration. Maintain its ordering at exact floating-point gap ties.
            val startSec = (it.startSample / 800L) * .05
            Times(startSec, startSec + (it.endSample - it.startSample) / RATE.toDouble())
        }
    }, checkCancelled)

    /**
     * Splitter coordinates are relative to the supplied [start, end) PCM range.
     * The checkpoint must come from Android's normalized mono 16kHz WAV.
     */
    fun detect(
        total: Long,
        split: (start: Long, end: Long, pass: Pass) -> List<Times>,
        checkCancelled: () -> Unit = {},
    ): Result {
        require(total >= 0)
        if (total == 0L) return Result(0, 0, 0, emptyList())
        val seconds = total / RATE.toDouble()
        checkCancelled()
        val coarse = split(0, total, Pass(.3, 2700.0, min(seconds * .95, 1.8), 32))
        check(coarse.size <= MAX_PIECES) { "Too many Auditok scenes. Split the source or choose fixed windows." }
        val pieces = ArrayList<Times>()
        var fine = 0
        var fixed = 0
        fun add(start: Double, end: Double) {
            if (end <= start) return
            check(pieces.size < MAX_PIECES) { "Too many Auditok scenes. Split the source or choose fixed windows." }
            pieces += Times(start, end)
        }
        for (chapter in coarse) {
            checkCancelled()
            val duration = chapter.end - chapter.start
            if (duration <= MAXIMUM) {
                add(chapter.start, chapter.end)
                continue
            }
            // Upstream extracts pass-two input with int(seconds * sampleRate).
            val from = (chapter.start * RATE).toLong().coerceIn(0, total)
            val until = (chapter.end * RATE).toLong().coerceIn(from, total)
            val regions = split(from, until, Pass(.3, 47.0, min(duration * .95, .94), 38))
            if (regions.isNotEmpty()) for (region in regions) {
                checkCancelled()
                if (region.end > region.start) {
                    add(chapter.start + region.start, chapter.start + region.end)
                    fine++
                }
            } else {
                // This is Auditok's documented in-mode fallback, not a mode change.
                val chunks = ceil(duration / MAXIMUM).toInt()
                repeat(chunks) { i ->
                    checkCancelled()
                    val start = chapter.start + i * MAXIMUM
                    val end = min(chapter.start + (i + 1) * MAXIMUM, chapter.end)
                    if (end > start) { add(start, end); fixed++ }
                }
            }
        }
        pieces.sortWith(compareBy(Times::start, Times::end))
        val ranges = joinShort(pieces, MINIMUM, MAXIMUM, checkCancelled).mapNotNull {
            val start = (it.start * RATE).toLong().coerceIn(0, total)
            val end = (it.end * RATE).toLong().coerceIn(start, total)
            if (end > start) SampleSpan(start, end) else null
        }
        return Result(coarse.size, fine, fixed, ranges)
    }

    /** Shortest neighboring gap wins; left wins a tie. Retain all surviving pieces in order. */
    internal fun joinShort(
        input: List<Times>, minimum: Double, maximum: Double, checkCancelled: () -> Unit = {},
    ): List<Times> {
        if (input.size < 2 || minimum <= 0) return input
        val groups = input.toMutableList()
        for (limit in listOf(maximum, maximum + minimum)) {
            var i = 0
            while (i < groups.size && groups.size > 1) {
                checkCancelled()
                val here = groups[i]
                if (here.end - here.start >= minimum) { i++; continue }
                val left = groups.getOrNull(i - 1)
                val right = groups.getOrNull(i + 1)
                val leftGood = left != null && here.end - left.start <= limit
                val rightGood = right != null && right.end - here.start <= limit
                if (!leftGood && !rightGood) { i++; continue }
                if (leftGood && (!rightGood || here.start - left!!.end <= right!!.start - here.end)) {
                    groups[i - 1] = Times(left!!.start, here.end)
                    groups.removeAt(i)
                } else {
                    groups[i] = Times(here.start, right!!.end)
                    groups.removeAt(i + 1)
                }
                // Only the merged group and its immediate neighbors can change eligibility.
                i = maxOf(0, i - 2)
            }
        }
        return groups
    }
}
