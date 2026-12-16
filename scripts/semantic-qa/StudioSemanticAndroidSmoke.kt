package com.studiosubtitle

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.File

/** CI-only runtime proof; copied into the x86 test APK by the emulator workflow. */
class StudioSemanticAndroidSmoke : Instrumentation() {
    override fun onCreate(args: Bundle?) {
        super.onCreate(args)
        start()
    }

    override fun onStart() {
        val result = Bundle()
        try {
            val dir = targetContext.filesDir
            val wav = File(dir, "ja-fixture.wav")
            val model = File(dir, "whisperseg-ja-asmr.onnx")
            val n = StudioMedia.wavSampleCount(wav)
            check(n == 115200L)
            check(model.length() == 119137398L)
            val semantic = StudioSemanticScenes.detect(n, { start, count ->
                StudioMedia.readWavWindow(wav, start, count)
            }, minimum = 12.0, maximum = 48.0)
            check(semantic.size == 1 && semantic.first().startSec == 0.0 && semantic.first().endSec == 7.2)
            val actual = StudioSemanticWavRanges.padded(semantic, n)
            check(actual == listOf(SampleSpan(0L, n)))
            val whole = ChronosWhisperSeg.detectRanges(wav, model, n, actual,
                NativeRecipe.ChronosQwen, NativeSensitivity.Balanced, {}, {_, _, _ ->})
            check(whole.size == 3)
            val padded = listOf(SampleSpan(0, 70000), SampleSpan(56000, n))
            val progress = mutableListOf<Float>()
            val split = ChronosWhisperSeg.detectRanges(wav, model, n, padded,
                NativeRecipe.ChronosQwen, NativeSensitivity.Balanced, {}, { count, total, f ->
                    check(count in 1..total && total == 2)
                    if (f != null) progress += f
                })
            check(progress.size == 2 && progress[0] < progress[1] && progress[1] == 1f)
            check(split.isNotEmpty() && split.all { it.audio.start >= 0 && it.audio.end in (it.audio.start+1)..n })
            check(split.any { it.audio.start >= 56000 })
            val fixtures = split.mapIndexed { i,g -> Cue(g.audio.start / 16, g.audio.end / 16, "cue-$i") }
            val resolved = StudioSemanticCueOverlap.resolve(fixtures)
            check(resolved.cues.zipWithNext().all { (a, b) -> a.endMs <= b.startMs })
            // Verify actual small positional FileChannel operations and cleanup on Android's private cache.
            val scratch = File(targetContext.cacheDir, "semantic-qa-ward").also { check(it.mkdirs() || it.isDirectory) }
            WardTileCache.open(scratch, 10, 1).use {
                it.put(1, 5, 12.25)
                it.put(2, 9, 99.0)
                check(it.get(1, 5) == 12.25 && it.get(9, 2) == 99.0)
            }
            check(scratch.list().orEmpty().isEmpty())
            result.putString("stream", "PASS: Semantic ranges ran through the real WhisperSeg Android runtime, preserving scene-local timing.")
            finish(Activity.RESULT_OK, result)
        } catch (e: Throwable) {
            result.putString("stream", android.util.Log.getStackTraceString(e))
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
