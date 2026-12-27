package com.studiosubtitle

import java.io.File

/** Upstream ChronosJAV WhisperSeg presets, with the current Android VAD-only framing. */
internal object ChronosWhisperSeg {
    private const val rate = 16_000
    data class Group(val audio: SampleSpan, val displayStart: Long)
    data class Preset(val decoder: WhisperSegDecoder.Settings, val groupMs: Int, val gapMs: Int)

    fun preset(recipe: NativeRecipe, sensitivity: NativeSensitivity): Preset {
        require(recipe.isChronos)
        val minSpeech = when (sensitivity) {
            NativeSensitivity.Conservative -> 150
            NativeSensitivity.Balanced -> 100
            NativeSensitivity.Aggressive -> 80
        }
        val silence = when (sensitivity) {
            NativeSensitivity.Conservative -> 200
            NativeSensitivity.Balanced -> 100
            NativeSensitivity.Aggressive -> 80
        }
        if (recipe == NativeRecipe.ChronosQwen)
            return Preset(WhisperSegDecoder.Settings(.25f, minSpeech, silence, 4000, 100, 100), 3000, 300)
        return when (sensitivity) {
            NativeSensitivity.Conservative -> Preset(WhisperSegDecoder.Settings(
                .35f, minSpeech, silence, 4000, 100, 100, dipSearchFrom = .3, dipAcceptAny = true), 3000, 300)
            NativeSensitivity.Balanced -> Preset(WhisperSegDecoder.Settings(
                .30f, minSpeech, silence, 4000, 50, 50, dipSearchFrom = .3, dipAcceptAny = true), 2500, 250)
            NativeSensitivity.Aggressive -> Preset(WhisperSegDecoder.Settings(
                .15f, minSpeech, silence, 4000, 0, 30, speechStartThreshold = .30f, offline = true,
                growFloor = .15f, gapMergeMs = 350, splitSmoothMs = 120), 2000, 200)
        }
    }

    fun group(segments: List<WhisperSegDecoder.Segment>, selection: Preset): List<Group> {
        if (segments.isEmpty()) return emptyList()
        var a = segments.first().start
        var refined = segments.first().speechStart ?: a
        var b = segments.first().end
        val out = mutableListOf<Group>()
        for (segment in segments.drop(1)) {
            if (segment.start - b > selection.gapMs * (rate / 1000) ||
                segment.end - a > selection.groupMs * (rate / 1000)) {
                out += Group(SampleSpan(a, b), refined.coerceIn(a, b - 1))
                a = segment.start
                refined = segment.speechStart ?: a
            }
            b = segment.end
        }
        out += Group(SampleSpan(a, b), refined.coerceIn(a, b - 1))
        return out
    }

    suspend fun detect(wav: File, model: File, count: Long, recipe: NativeRecipe, sensitivity: NativeSensitivity,
        checkCancelled: () -> Unit, onWindow: (Int, Int, Float?) -> Unit): List<Group> =
        detectRanges(wav, model, count, listOf(SampleSpan(0L, count)), recipe, sensitivity, checkCancelled, onWindow)

    /**
     * Match desktop per-scene feature and VAD resets without reopening ONNX for every scene.
     * Padded ranges intentionally overlap; raw groups keep absolute times for later stitching.
     */
    suspend fun detectRanges(wav: File, model: File, sourceSamples: Long, ranges: List<SampleSpan>,
        recipe: NativeRecipe, sensitivity: NativeSensitivity, checkCancelled: () -> Unit,
        onWindow: (Int, Int, Float?) -> Unit): List<Group> {
        if (ranges.isEmpty()) return emptyList()
        val window = WhisperSegFeatures.samples
        fun windows(range: SampleSpan): Long = 1 + (range.end - range.start - 1) / window
        require(ranges.all { it.start >= 0 && it.end > it.start && it.end <= sourceSamples })
        require(ranges.zipWithNext().all { (a, b) -> b.start >= a.start })
        val total = ranges.sumOf(::windows)
        require(total in 1..Int.MAX_VALUE.toLong())
        val allAudio = ranges.sumOf { it.end - it.start }
        var doneSamples = 0L
        var step = 0
        val selection = preset(recipe, sensitivity)
        val groups = mutableListOf<Group>()
        WhisperSegRuntime.open(model, Runtime.getRuntime().availableProcessors().coerceIn(2, 4)).use { backend ->
            for (range in ranges) {
                checkCancelled()
                val count = range.end - range.start
                val spanCount = windows(range)
                require(spanCount <= Int.MAX_VALUE.toLong() / WhisperSegRuntime.outputFrames)
                val probabilities = FloatArray(spanCount.toInt() * WhisperSegRuntime.outputFrames)
                for (localStep in 0 until spanCount.toInt()) {
                    checkCancelled()
                    step += 1
                    onWindow(step, total.toInt(), null)
                    val localFrom = localStep.toLong() * window
                    val size = minOf(window.toLong(), count - localFrom).toInt()
                    val audio = StudioMedia.readWavWindow(wav, range.start + localFrom, size)
                    check(audio.size == size)
                    val p = backend.probabilities(audio, checkCancelled)
                    p.copyInto(probabilities, localStep * WhisperSegRuntime.outputFrames)
                    doneSamples += size
                    onWindow(step, total.toInt(), doneSamples.toFloat() / allAudio)
                }
                val sceneGroups = group(WhisperSegDecoder.segments(probabilities, count, selection.decoder), selection)
                sceneGroups.mapTo(groups) { g ->
                    Group(SampleSpan(range.start + g.audio.start, range.start + g.audio.end),
                        range.start + g.displayStart)
                }
            }
        }
        return groups
    }
}
