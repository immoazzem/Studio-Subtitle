package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * WhisperJAV v1.10.4, timing_rules.py T1–T3/T5, and the regroup-off
 * aligner-free branch of SubtitlePipelineOrchestrator's reconstruction.
 * Model text is never used; only a later start within the VAD group is allowed.
 */
internal object ChronosWhisperTiming {
    private const val HEADER_BYTES = Int.SIZE_BYTES
    private const val RECORD_BYTES = Long.SIZE_BYTES + Float.SIZE_BYTES + Int.SIZE_BYTES
    private const val SAMPLES_PER_CENTISECOND = 160L
    private const val SAMPLES_PER_MILLISECOND = 16L
    private const val NO_SPEECH_THRESHOLD = 0.6

    /**
     * Little-endian signed count, followed by (onset in centiseconds, no-speech
     * probability, has-text flag). A negative onset means no DTW text onset.
     * A negative probability is the binding's legitimate "not reported" value.
     * Null, invalid, or empty timing keeps the recognized cue as-is.
     */
    fun apply(cue: Cue, group: SampleSpan, payload: ByteArray?): Cue {
        if (payload == null || payload.size < HEADER_BYTES ||
            (payload.size - HEADER_BYTES) % RECORD_BYTES != 0 ||
            group.start < 0L || group.end <= group.start) return cue

        val buffer = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val count = buffer.int
        if (count != (payload.size - HEADER_BYTES) / RECORD_BYTES) return cue

        var firstOnset = -1L
        repeat(count) {
            val onset = buffer.long
            val noSpeech = buffer.float
            val hasText = buffer.int
            if (hasText !in 0..1) return cue
            if (firstOnset < 0L && onset >= 0L && hasText == 1 &&
                noSpeech.isFinite() && noSpeech.toDouble() < NO_SPEECH_THRESHOLD) firstOnset = onset
        }

        // The reference uses the first counted segment, even if it is outside the
        // frame; it does not search for a later candidate. Guard before multiplying.
        val durationSamples = group.end - group.start
        if (firstOnset !in 0..(durationSamples - 1L) / SAMPLES_PER_CENTISECOND) return cue

        val startMs = (group.start + firstOnset * SAMPLES_PER_CENTISECOND) / SAMPLES_PER_MILLISECOND
        return if (startMs > cue.startMs && startMs < cue.endMs) cue.copy(startMs = startMs) else cue
    }
}
