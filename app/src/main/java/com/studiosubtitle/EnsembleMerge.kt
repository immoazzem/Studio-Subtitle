package com.studiosubtitle

import kotlin.math.abs

/** Cue-level port of WhisperJAV's ensemble/merge.py at 18d29a5. */
object EnsembleMerge {
    enum class Strategy(val id: String) {
        FULL("full_merge"),
        PASS1_PRIMARY("pass1_primary"),
        PASS2_PRIMARY("pass2_primary"),
        PASS1_OVERLAP("pass1_overlap"),
        PASS2_OVERLAP("pass2_overlap"),
        SMART("smart_merge"),
        LONGEST("longest");

        companion object {
            fun fromId(id: String): Strategy = entries.firstOrNull { it.id == id }
                ?: throw IllegalArgumentException("Unknown ensemble merge strategy: $id")
        }
    }

    data class Result(val cues: List<Cue>, val pass1Count: Int, val pass2Count: Int,
                      val dedupRemoved: Int, val strategy: Strategy)

    fun merge(pass1: List<Cue>, pass2: List<Cue>, strategy: Strategy = Strategy.SMART): Result {
        val before = when (strategy) {
            Strategy.FULL -> (pass1 + pass2).sortedBy(Cue::startMs)
            Strategy.PASS1_PRIMARY -> primaryFill(pass1, pass2, false)
            Strategy.PASS2_PRIMARY -> primaryFill(pass2, pass1, false)
            Strategy.PASS1_OVERLAP -> primaryFill(pass1, pass2, true)
            Strategy.PASS2_OVERLAP -> primaryFill(pass2, pass1, true)
            Strategy.SMART -> matching(pass1, pass2, ::chooseTiming)
            Strategy.LONGEST -> matching(pass1, pass2) { a, b ->
                if (qualityLength(a.text) >= qualityLength(b.text)) a else b
            }
        }
        val dedup = ArrayList<Cue>(before.size)
        for (cue in before) {
            if (dedup.isEmpty() || cue.text.trim() != dedup.last().text.trim()) {
                dedup += cue
            }
        }
        return Result(dedup, pass1.size, pass2.size, before.size - dedup.size, strategy)
    }

    private fun primaryFill(primary: List<Cue>, secondary: List<Cue>, tolerance: Boolean): List<Cue> {
        return (primary + secondary.filter { candidate ->
            primary.none { base ->
                val overlap = overlapMs(base, candidate)
                overlap > 0 && (!tolerance || overlap > duration(base) * 0.30)
            }
        }).sortedBy(Cue::startMs)
    }

    private fun matching(pass1: List<Cue>, pass2: List<Cue>, choose: (Cue, Cue) -> Cue): List<Cue> {
        // Match in original pass order, keeping the first candidate on equal overlap.
        // Upstream returns the populated input as-is when the other pass is empty.
        if (pass1.isEmpty()) return pass2
        if (pass2.isEmpty()) return pass1
        val used = BooleanArray(pass2.size)
        val merged = ArrayList<Cue>(pass1.size + pass2.size)
        for (a in pass1) {
            var best = -1
            var bestRatio = 0.0
            for ((i, b) in pass2.withIndex()) {
                if (used[i]) continue
                val shortest = minOf(duration(a), duration(b))
                val ratio = if (shortest > 0) overlapMs(a, b).toDouble() / shortest else 0.0
                if (ratio > bestRatio) {
                    best = i
                    bestRatio = ratio
                }
            }
            if (best >= 0 && bestRatio >= 0.30) {
                used[best] = true
                merged += choose(a, pass2[best])
            } else {
                merged += a
            }
        }
        for ((i, b) in pass2.withIndex()) if (!used[i]) merged += b
        return merged.sortedBy(Cue::startMs)
    }

    private fun chooseTiming(a: Cue, b: Cue): Cue {
        val overlap = overlapMs(a, b)
        val coverageDelta = coverage(a, overlap) - coverage(b, overlap)
        if (abs(coverageDelta) > 0.05) return if (coverageDelta >= 0) a else b
        val aLength = qualityLength(a.text)
        val bLength = qualityLength(b.text)
        if (aLength != bLength) return if (aLength > bLength) a else b
        if (duration(a) != duration(b)) return if (duration(a) < duration(b)) a else b
        return if (a.startMs <= b.startMs) a else b
    }

    private fun overlapMs(a: Cue, b: Cue): Long =
        (minOf(a.endMs, b.endMs) - maxOf(a.startMs, b.startMs)).coerceAtLeast(0L)

    private fun duration(cue: Cue): Long = cue.endMs - cue.startMs

    private fun coverage(cue: Cue, overlapMs: Long): Double =
        if (duration(cue) > 0) (overlapMs.toDouble() / duration(cue)).coerceIn(0.0, 1.0) else 0.0

    private fun qualityLength(text: String): Int {
        // Python len and set use Unicode code points, not UTF-16 code units.
        val codePoints = text.trim().codePoints().toArray()
        if (codePoints.isEmpty() || codePoints.toSet().size.toDouble() / codePoints.size < 0.20) return 0
        return codePoints.size
    }
}
