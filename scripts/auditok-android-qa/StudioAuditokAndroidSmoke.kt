package com.studiosubtitle

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.File

class StudioAuditokAndroidSmoke : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            fun scenes(file: File) = StudioAuditokScenes.detectPcm(
                StudioMedia.wavSampleCount(file), { start, size ->
                    val values = StudioMedia.readWavWindow(file, start, size)
                    ShortArray(values.size) { (values[it] * 32767f).toInt().coerceIn(-32768,32767).toShort() }
                },
            )
            val wav = File(targetContext.filesDir, "chapters.wav")
            val chapter = scenes(wav)
            val expected = listOf(SampleSpan(0, 288_000), SampleSpan(480_000, 768_000))
            check(chapter.ranges == expected && chapter.coarse == 2 && chapter.fine == 0 && chapter.fixed == 0) {
                "Unexpected Auditok chapter ranges: $chapter"
            }
            val fine = scenes(File(targetContext.filesDir, "fine-synthetic.wav"))
            check(fine.ranges == listOf(SampleSpan(0,224000), SampleSpan(244000,468000),
                SampleSpan(488000,712000), SampleSpan(732000,956000)) &&
                fine.coarse == 1 && fine.fine == 4 && fine.fixed == 0) { "Unexpected true Auditok pass-2 result: $fine" }
            val model = File(targetContext.filesDir, "whisperseg-ja-asmr.onnx")
            var progressed = false
            val groups = ChronosWhisperSeg.detectRanges(wav, model, StudioMedia.wavSampleCount(wav), chapter.ranges,
                NativeRecipe.ChronosAnime, NativeSensitivity.Balanced, {}, { _, _, progress ->
                    if (progress != null && progress >= 0.99f) progressed = true
                })
            check(progressed)
            check(groups.any { it.audio.start in 0L until 288000L } && groups.any { it.audio.start in 480000L until 768000L }) {
                "Real WhisperSeg should produce groups in both chapters: $groups"
            }
            check(groups.all { g -> expected.any { g.audio.start >= it.start && g.audio.end <= it.end } &&
                g.displayStart in g.audio.start until g.audio.end }) { "Group overlaps the silent separator: $groups" }
            result.putString("stream", "\nPASS: Auditok 2 natural chapters, 4 true pass-2 regions on a synthetic test, and ${groups.size} real WhisperSeg groups with absolute offsets; no separator groups.\n$groups\n")
            finish(Activity.RESULT_OK, result)
        } catch (e: Throwable) {
            result.putString("stream", "\nFAIL: ${e.stackTraceToString()}\n")
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
