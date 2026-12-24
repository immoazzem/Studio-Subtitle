package com.studiosubtitle

import java.io.File

/**
 * Bounded experimental app-job adapter. Unlike the normal recipes, this uses
 * the local pinned Balanced bundle and strict multi-window export. It never
 * falls back to Tiny or treats incomplete timing as a successful transcript.
 */
internal object StudioClassicBalancedJob {
    private const val maxSamples = 120L * 16_000
    private const val modelMemoryFloor = 4L * 1024 * 1024 * 1024

    fun requireMemory(available: Long, threshold: Long, lowMemory: Boolean) {
        // Safety floor, not a measured Android requirement. Host peak was ~3 GiB.
        check(!lowMemory && available >= maxOf(threshold, modelMemoryFloor)) {
            "Not enough available device memory for Classic Balanced QA. Try the other transcription engines."
        }
    }

    fun run(
        samples: Long,
        read: (Long, Int) -> FloatArray,
        scan: ((Long, FloatArray) -> Unit) -> Unit,
        prepareBalanced: () -> File,
        recognize: (File, Long, List<StudioClassicSpeechMap.Span>, (Long, Int) -> FloatArray,
                    () -> Unit, (Long, Long) -> Unit) -> StudioClassicBalancedMultiTrial.Result =
            StudioClassicBalancedMultiTrial::runVerified,
        checkResources: () -> Unit = {},
        checkCancelled: () -> Unit = {},
        onStage: (String, Float?) -> Unit = { _, _ -> },
    ): StudioClassicBalancedMultiTrial.Result {
        checkCancelled()
        require(samples in 1..maxSamples) {
            "Classic Balanced QA accepts clips no longer than 2 minutes. Your audio was not trimmed."
        }
        checkResources()
        onStage("Detecting speech · Silero", null)
        val spans = mutableListOf<StudioClassicSpeechMap.Span>()
        val detector = StudioSileroV6Spans(samples,
            StudioSileroV6Spans.Options(minSilenceMs = 400, padMs = 100),
            checkCancelled) {
            check(spans.size < 4096) { "Too many speech ranges for Classic Balanced QA." }
            spans += StudioClassicSpeechMap.Span(it.start, it.end)
        }
        var rows = 0L
        val expectedRows = samples / 512 + 1
        scan { start, probabilities ->
            checkCancelled()
            check(start == rows && probabilities.isNotEmpty() && probabilities.size <= expectedRows - rows) {
                "Incomplete or out-of-order Classic speech detection."
            }
            detector.accept(probabilities)
            rows += probabilities.size
            onStage("Detecting speech · Silero", rows.toFloat() / expectedRows)
        }
        detector.finish()
        checkCancelled()
        val mapped = StudioClassicSpeechMap(spans, samples).samples
        fun absent(status: StudioClassicBalancedMultiTrial.Status,
                   reason: StudioClassicBalancedMultiTrial.Reason? = null) =
            StudioClassicBalancedMultiTrial.Result(status, reason, emptyList(), "", 0, 0, 0)
        // Never download the large model when this bounded timing algorithm
        // already knows it cannot preserve the full mapped extent.
        if (mapped == 0L) return absent(StudioClassicBalancedMultiTrial.Status.NO_MAPPED_SPEECH)
        if (mapped % 160L != 0L) return absent(StudioClassicBalancedMultiTrial.Status.INCOMPLETE,
            StudioClassicBalancedMultiTrial.Reason.UNALIGNED_EXTENT)
        if (mapped < 320L) return absent(StudioClassicBalancedMultiTrial.Status.INCOMPLETE,
            StudioClassicBalancedMultiTrial.Reason.SUBSTRIDE)

        checkResources()
        checkCancelled()
        onStage("Verifying Classic Balanced large-v2 model", null)
        val directory = prepareBalanced()
        checkCancelled()
        checkResources()
        onStage("Transcribing Japanese · Classic Balanced QA", null)
        val result = recognize(directory, samples, spans, read, checkCancelled) { at, total ->
            checkCancelled()
            check(total == mapped / 160L && at in 1..total) { "Invalid Classic Balanced progress." }
            onStage("Transcribing Japanese · Classic Balanced QA", at.toFloat() / total)
        }
        checkCancelled()
        if (result.status == StudioClassicBalancedMultiTrial.Status.COMPLETE) {
            check(result.reason == null && result.consumedFrames == mapped / 160L &&
                result.windows > 0 && result.committedTokens > 0 && result.cues.isNotEmpty() &&
                StudioClassicPreviewAssets.validCues(result.cues, samples) &&
                result.srt == Subtitle.srt(result.cues, preserveRecognizerSpacing = true)) {
                "Classic Balanced returned incomplete or invalid timing. No subtitles were saved."
            }
        } else {
            check(result.cues.isEmpty() && result.srt.isEmpty()) {
                "Classic Balanced returned an unfinished transcript. No subtitles were saved."
            }
        }
        return result
    }
}
