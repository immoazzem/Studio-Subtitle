package com.studiosubtitle

/** FireRed offline postprocessing, followed by WhisperJAV v1.10.4 VAD grouping.
 * References: FireRedTeam/FireRedVAD c30ec49e's Apache-2.0 vad_postprocessor.py
 * (Copyright 2026 Xiaohongshu) and WhisperJAV 18d29a5's Chronos/FireRed settings.
 * Pass each timeline frame exactly once; inference-window stitching is the caller's job.
 */
internal object ChronosVad {
    enum class Generator { ANIME, QWEN }
    enum class Sensitivity { CONSERVATIVE, BALANCED, AGGRESSIVE }

    private const val hop = 160L
    private const val window = 5
    private const val maxSpeech = 400

    fun groups(
        probabilities: FloatArray,
        totalSamples: Long,
        generator: Generator,
        sensitivity: Sensitivity,
    ): List<SampleSpan> {
        if (totalSamples <= 0 || probabilities.isEmpty()) return emptyList()
        val minFrames = when (sensitivity) {
            Sensitivity.CONSERVATIVE -> 25
            Sensitivity.BALANCED -> 20
            Sensitivity.AGGRESSIVE -> 15
        }
        val threshold = when (sensitivity) {
            Sensitivity.CONSERVATIVE -> 0.50
            Sensitivity.BALANCED -> 0.40
            Sensitivity.AGGRESSIVE -> 0.30
        }
        val anime = generator == Generator.ANIME
        val before = if (anime) 800L else 1600L
        val after = if (!anime) 1600L else when (sensitivity) {
            Sensitivity.CONSERVATIVE -> 4000L
            Sensitivity.BALANCED -> 2400L
            Sensitivity.AGGRESSIVE -> 1600L
        }
        val maxGroup = if (!anime) 48_000L else when (sensitivity) {
            Sensitivity.CONSERVATIVE -> 112_000L
            Sensitivity.BALANCED -> 96_000L
            Sensitivity.AGGRESSIVE -> 80_000L
        }
        val maxGap = if (anime) 16_000L else 4800L

        val result = mutableListOf<SampleSpan>()
        var groupStart = -1L
        var groupEnd = -1L
        fun emitGroup() {
            if (groupStart >= 0 && groupEnd - groupStart >= 3200) {
                result.add(SampleSpan(groupStart, groupEnd))
            }
        }
        fun addSegment(startFrame: Int, endFrame: Int, toEof: Boolean) {
            val start = maxOf(0L, groupEnd, startFrame * hop - before)
            // FireRed extends an EOF-reaching prediction through the final feature frame.
            val end = minOf(totalSamples, endFrame * hop + (if (toEof) 400 else 0) + after)
            if (end <= start) return
            if (groupStart < 0 || start - groupEnd > maxGap || end - groupStart > maxGroup) {
                emitGroup()
                groupStart = start
            }
            groupEnd = end
        }

        val size = minOf(probabilities.size.toLong(), (totalSamples - 1) / hop + 1).toInt()
        val decisions = decide(probabilities, size, threshold, minFrames)
        var runStart = 0
        while (runStart < size) {
            if (!decisions[runStart]) { runStart++; continue }
            var end = runStart + 1
            while (end < size && decisions[end]) end++
            var start = runStart
            while (end - start > maxSpeech) {
                var split = start + maxSpeech / 2
                for (i in split + 1 until start + maxSpeech) {
                    if (probability(probabilities[i]) < probability(probabilities[split])) split = i
                }
                addSegment(start, split, false)
                start = split + 1
            }
            addSegment(start, end, end == size)
            runStart = end
        }
        emitGroup()
        return result
    }

    private fun probability(p: Float): Double = if (p.isFinite()) p.toDouble().coerceIn(0.0, 1.0) else 0.0

    private fun decide(p: FloatArray, size: Int, threshold: Double, minFrames: Int): BooleanArray {
        val decisions = BooleanArray(size)
        var confirmed = false
        var streakStart = -1
        for (i in 0 until size) {
            val first = maxOf(0, i + 1 - window)
            var mean = 0.0
            for (j in first..i) mean += probability(p[j])
            val detected = mean / (i - first + 1) >= threshold
            if (detected == confirmed) {
                streakStart = -1
            } else {
                if (streakStart == -1) streakStart = i
                if (i - streakStart >= minFrames) {
                    confirmed = detected
                    if (confirmed) decisions.fill(true, streakStart, i)
                    streakStart = -1
                }
            }
            decisions[i] = confirmed
        }

        // Backdate rising edges, then bridge short interior silences, in this order.
        var last = false
        for (i in decisions.indices) {
            val active = decisions[i]
            if (active && !last) decisions.fill(true, maxOf(0, i - window), i)
            last = active
        }
        var lastActive = -1
        for (i in decisions.indices) {
            if (!decisions[i]) continue
            if (lastActive >= 0 && i - lastActive - 1 < minFrames) {
                decisions.fill(true, lastActive + 1, i)
            }
            lastActive = i
        }
        return decisions
    }
}
