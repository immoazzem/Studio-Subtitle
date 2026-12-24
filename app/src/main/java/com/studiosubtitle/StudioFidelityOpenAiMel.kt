package com.studiosubtitle

/**
 * The QA-only numeric front end for Fidelity's official OpenAI large-v2.
 * Input is the contiguous WhisperPro group; neither Fast packing nor CT2
 * log-mels are interchangeable. No ASR decoder, export, or UI dispatch.
 * Band-major FP32 CPU features. OpenAI Whisper is MIT (see bundled notice).
 */
internal object StudioFidelityOpenAiMel {
    const val bands = 80
    const val windowFrames = 3000
    private val loaded by lazy { System.loadLibrary("studiosubtitle_fidelity_mel") }
    private external fun nativePaddedMel(pcm: FloatArray): FloatArray

    data class Window(val seek: Int, val framesRead: Int, val values: FloatArray)
    class Padded internal constructor(val samples: Int, internal val values: FloatArray) {
        val contentFrames: Int = samples / 160
        val paddedFrames: Int = contentFrames + windowFrames
        init {
            require(samples in 1..StudioClassicFidelityPlan.maxQaSamples.toInt() && values.size == bands * paddedFrames)
        }
        /** Matches transcribe()'s selected content slice, then pad_or_trim in
         * feature space. Never feed the normalized STFT right pad to the encoder. */
        fun window(seek: Int, clipEnd: Int = contentFrames, checkCancelled: () -> Unit = {}): Window? {
            require(seek >= 0 && clipEnd in 0..contentFrames)
            checkCancelled()
            if (seek >= clipEnd) return null
            val n = minOf(windowFrames, clipEnd - seek)
            val out = FloatArray(bands * windowFrames)
            for (b in 0 until bands) {
                checkCancelled()
                val start = b * paddedFrames + seek
                values.copyInto(out, b * windowFrames, start, start + n)
            }
            return Window(seek, n, out)
        }
    }
    fun fromPcm(pcm: FloatArray, checkCancelled: () -> Unit = {}): Padded {
        checkCancelled()
        require(pcm.size in 1..StudioClassicFidelityPlan.maxQaSamples.toInt())
        loaded
        val result = nativePaddedMel(pcm)
        checkCancelled()
        return Padded(pcm.size, result)
    }
    fun forGroup(group: StudioClassicFidelityPlan.Group, read: (Long, Int) -> FloatArray,
                 checkCancelled: () -> Unit = {}): Padded =
        fromPcm(group.materialize(read, checkCancelled), checkCancelled)
}
