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

    fun detect(wav: File, model: File, count: Long, recipe: NativeRecipe, sensitivity: NativeSensitivity,
        checkCancelled: () -> Unit, onWindow: (Int, Int, Float?) -> Unit): List<Group> {
        val window = WhisperSegFeatures.samples
        val spanCount = (count + window - 1) / window
        require(spanCount in 1..(Int.MAX_VALUE / WhisperSegRuntime.outputFrames).toLong())
        val total = spanCount.toInt()
        val probabilities = FloatArray(total * WhisperSegRuntime.outputFrames)
        WhisperSegRuntime.open(model, Runtime.getRuntime().availableProcessors().coerceIn(2, 4)).use { backend ->
            for (step in 0 until total) {
                checkCancelled()
                onWindow(step + 1, total, null)
                val from = step.toLong() * window
                val size = minOf(window.toLong(), count - from).toInt()
                val audio = StudioMedia.readWavWindow(wav, from, size)
                check(audio.size == size)
                val p = backend.probabilities(audio, checkCancelled)
                p.copyInto(probabilities, step * WhisperSegRuntime.outputFrames)
                onWindow(step + 1, total, (from + size).toFloat() / count)
            }
        }
        val selection = preset(recipe, sensitivity)
        return group(WhisperSegDecoder.segments(probabilities, count, selection.decoder), selection)
    }
}
