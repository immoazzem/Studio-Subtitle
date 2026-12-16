package com.studiosubtitle

/** Test-only truth table for the pinned native Faster-Whisper Balanced resolver. */
internal object DesktopBalancedVadDefaults {
    const val desktopModel = "4.0"
    enum class Sensitivity { CONSERVATIVE, BALANCED, AGGRESSIVE }
    fun resolve(sensitivity: Sensitivity): StudioSileroV6Spans.Options {
        val (threshold, minimum, maximum, padding) = when (sensitivity) {
            Sensitivity.CONSERVATIVE -> listOf(.50, 150.0, 7.0, 500.0)
            Sensitivity.BALANCED -> listOf(.40, 100.0, 6.0, 400.0)
            Sensitivity.AGGRESSIVE -> listOf(.30, 80.0, 6.0, 300.0)
        }
        return StudioSileroV6Spans.Options(threshold = threshold,
            minSpeechMs = minimum.toInt(), maxSpeechSeconds = maximum,
            minSilenceMs = 300, padMs = padding.toInt())
    }
}
fun main() {
    generateSequence(::readLine).forEach { line ->
        val (key, sampleCount, probs) = line.split(' ', limit=3)
        val spans=mutableListOf<StudioSileroV6Spans.Span>()
        val opts=DesktopBalancedVadDefaults.resolve(DesktopBalancedVadDefaults.Sensitivity.valueOf(key))
        val detector=StudioSileroV6Spans(sampleCount.toLong(), opts, emit = spans::add)
        probs.split(',').chunked(31).forEach { block ->
            detector.accept(FloatArray(block.size) { block[it].toFloat() })
        }
        detector.finish()
        println(spans.joinToString(";") { "${it.start}:${it.end}" })
    }
}
