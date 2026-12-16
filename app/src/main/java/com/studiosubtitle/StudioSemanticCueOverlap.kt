package com.studiosubtitle

/**
 * In-memory equivalent of WhisperJAV v1.10.4 SceneOverlapResolver (MIT).
 * Apply only to the processed Chronos track after stitching padded windows.
 * Keep the original padded scene timings in the raw transcript.
 */
internal object StudioSemanticCueOverlap {
    data class Resolution(val cues: List<Cue>, val droppedNested: Int, val shiftedStarts: Int)

    fun resolve(input: List<Cue>): Resolution {
        if (input.size < 2) return Resolution(input, 0, 0)
        val ordered = input.sortedWith(compareBy<Cue> { it.startMs }.thenByDescending { it.endMs })
        val kept = ArrayList<Cue>(ordered.size)
        var dropped = 0
        var shifted = 0
        for (candidate in ordered) {
            val prior = kept.lastOrNull()
            if (prior == null) {
                kept += candidate
            } else if (candidate.startMs >= prior.startMs && candidate.endMs <= prior.endMs) {
                dropped++
            } else if (candidate.startMs == prior.startMs && candidate.endMs > prior.endMs) {
                kept[kept.lastIndex] = candidate
                dropped++
            } else if (prior.endMs > candidate.startMs) {
                val safeStart = prior.endMs + 1
                if (safeStart < candidate.endMs) {
                    kept += candidate.copy(startMs = safeStart)
                    shifted++
                } else {
                    dropped++
                }
            } else {
                kept += candidate
            }
        }
        return Resolution(kept, dropped, shifted)
    }
}
