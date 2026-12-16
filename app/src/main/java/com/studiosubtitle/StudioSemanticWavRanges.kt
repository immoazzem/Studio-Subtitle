package com.studiosubtitle

/** Sample boundaries for padded scene reads; same truncation as semantic_adapter.py. */
internal object StudioSemanticWavRanges {
    private const val Rate = 16_000
    fun padded(scenes: List<StudioSemanticScenes.Scene>, count: Long): List<SampleSpan> {
        require(count > 0)
        return scenes.mapNotNull { scene ->
            val start = ((scene.startSec - scene.startPadSec) * Rate).toLong().coerceIn(0L, count)
            val end = ((scene.endSec + scene.endPadSec) * Rate).toLong().coerceIn(0L, count)
            if (end > start) SampleSpan(start, end) else null
        }.sortedBy { it.start }
    }
}
