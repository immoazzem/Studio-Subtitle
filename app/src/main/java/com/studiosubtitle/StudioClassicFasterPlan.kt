package com.studiosubtitle

/**
 * The *input* of Classic Faster, before recognition. WhisperJAV v1.10.4 passes
 * the whole file to StableTSASR(turbo_mode=true), which sets batch_size=8.
 * Its pinned stable-ts fork dispatches to faster-whisper BatchedInferencePipeline.
 * These are that inner decoder's chunks, NOT the later stable-ts timestamp VAD,
 * Japanese regrouping or Balanced's sequential compressed-timeline seek loop.
 */
internal object StudioClassicFasterPlan {
    private const val sampleRate = 16_000
    private const val chunkSamples = 30 * sampleRate
    private const val batchSize = 8
    const val maxQaSamples = 120L * sampleRate // Android ORT checkpoint bound, not a desktop limit.

    data class Window internal constructor(val offsetSamples: Long, val sampleCount: Int,
        val ranges: List<StudioSileroV6Spans.Span>) {
        /** Materialize at most one 30 s input. Padding to MEL length belongs to the model stage. */
        fun materialize(read: (Long, Int) -> FloatArray, checkpoint: () -> Unit = {}): FloatArray {
            checkpoint()
            val out = FloatArray(sampleCount)
            var used = 0
            for (range in ranges) {
                var at = range.start
                while (at < range.end) {
                    checkpoint()
                    val n = minOf(32_768L, range.end-at).toInt()
                    val block = read(at, n)
                    check(block.size == n) { "Incomplete Faster audio checkpoint." }
                    block.copyInto(out, used)
                    used += n
                    at += n
                }
            }
            checkpoint()
            check(used == sampleCount)
            return out
        }
    }
    data class Plan internal constructor(val windows: List<Window>, val retainedSamples: Long) {
        val batches get() = windows.chunked(batchSize)
    }

    /** Only an ASR input plan. No decoder, model downloader or subtitle writer is accepted. */
    fun scan(samples: Long, scan: ((Long, FloatArray) -> Unit) -> Unit,
             checkpoint: () -> Unit = {}, progress: (Float) -> Unit = {}): Plan {
        checkpoint()
        require(samples in 1..maxQaSamples) {
            "Classic Faster input QA accepts up to 2 minutes. Audio was not trimmed."
        }
        val spans = mutableListOf<StudioSileroV6Spans.Span>()
        // The inner batch VAD defaults to threshold .5 (different from the later stable-ts
        // silence-adjustment threshold); faster-whisper overrides these two options only.
        val options = StudioSileroV6Spans.Options(maxSpeechSeconds = 30.0, minSilenceMs = 160)
        val detector = StudioSileroV6Spans(samples, options, checkpoint) { spans += it }
        var received = 0L
        val expected = samples / 512 + 1
        scan { first, probabilities ->
            checkpoint()
            check(first == received && probabilities.isNotEmpty() && probabilities.size <= expected - received) {
                "Out-of-order or incomplete Faster speech detection."
            }
            detector.accept(probabilities)
            received += probabilities.size
            progress(received.toFloat() / expected)
        }
        detector.finish() // rejects incomplete streams
        checkpoint()
        return pack(samples, spans, checkpoint)
    }

    /** Greedy packing from collect_chunks(). Offsets are on the *speech-only* timeline.
     * Source spans retain every sample, including the first span in a new chunk. The
     * pinned upstream's forward() consumes chunk metadata offset/duration, not its
     * auxiliary segment list (which can omit the first range after a rollover).
     */
    fun pack(samples: Long, spans: List<StudioSileroV6Spans.Span>, checkpoint: () -> Unit = {}): Plan {
        require(samples >= 0)
        val windows = mutableListOf<Window>()
        val current = mutableListOf<StudioSileroV6Spans.Span>()
        var previousEnd = 0L
        var offset = 0L
        var count = 0
        fun flush() {
            if (count != 0) {
                windows += Window(offset, count, current.toList())
                offset += count
                current.clear()
                count = 0
            }
        }
        for (span in spans) {
            checkpoint()
            require(span.start >= previousEnd && span.end > span.start && span.end <= samples) {
                "Invalid Faster VAD source span."
            }
            val size = span.end - span.start
            require(size <= chunkSamples) { "Faster VAD span exceeds the model window; no audio was truncated." }
            if (count + size > chunkSamples) flush()
            current += span
            count += size.toInt()
            previousEnd = span.end
        }
        flush()
        checkpoint()
        // Desktop emits an empty placeholder chunk on silence, but sends *zero* features for inference.
        return Plan(windows.toList(), offset)
    }
}
