package com.studiosubtitle

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.File

/** CI-only component. Never added to an APK artifact. */
class WhisperSegAndroidSmoke : Instrumentation() {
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
            val groups = ChronosWhisperSeg.detect(
                wav, model, n, NativeRecipe.ChronosQwen, NativeSensitivity.Balanced,
                checkCancelled = {}, onWindow = { _, _, _ -> }
            )
            check(groups.isNotEmpty())
            check(groups.all { it.audio.start >= 0 && it.audio.end > it.audio.start && it.audio.end <= n })
            check(groups.zipWithNext().all { (a, b) -> a.audio.end <= b.audio.start })
            result.putString("stream", "PASS: real WhisperSeg ONNX CPU detected ${groups.size} Japanese speech groups on Android 15.")
            finish(Activity.RESULT_OK, result)
        } catch (e: Throwable) {
            result.putString("stream", android.util.Log.getStackTraceString(e))
            finish(Activity.RESULT_CANCELED, result)
        }
    }
}
