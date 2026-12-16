package com.studiosubtitle

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class StudioWhisperTimingSmoke : Instrumentation() {
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        start()
    }

    override fun onStart() {
        val report = Bundle()
        try {
            System.loadLibrary("studiosubtitle_jni")
            val bytes = File(targetContext.filesDir, "neutral-ja.f32").readBytes()
            val pcm = FloatArray(bytes.size / Float.SIZE_BYTES)
            ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(pcm)
            val cls = NativeAsr::class.java
            val open = cls.getDeclaredMethod("openWhisperTimer", String::class.java).apply { isAccessible = true }
            val close = cls.getDeclaredMethod("closeWhisperTimer", Long::class.javaPrimitiveType).apply { isAccessible = true }
            val decode = cls.getDeclaredMethod("decodeWhisperTimer", Long::class.javaPrimitiveType,
                FloatArray::class.java, Int::class.javaPrimitiveType, NativeDecodeControl::class.java).apply { isAccessible = true }
            val handle = open.invoke(NativeAsr, File(targetContext.filesDir, "ggml-small.bin").absolutePath) as Long
            check(handle != 0L) { "Model did not open" }
            val payload = try {
                decode.invoke(NativeAsr, handle, pcm, 4, null) as ByteArray
            } finally {
                close.invoke(NativeAsr, handle)
            }
            val raw = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
            val count = raw.int
            check(count == 2 && raw.remaining() == count * 16) { "Expected precisely two JNI records; got $count" }
            val onsets = LongArray(count) {
                val onset = raw.long
                val noSpeech = raw.float
                val hasText = raw.int
                check(noSpeech.isFinite() && noSpeech < .6 && hasText == 1)
                onset
            }
            check(abs(onsets[0] - 196) <= 12 && abs(onsets[1] - 574) <= 12) {
                "Unexpected onsets: ${onsets.joinToString()}"
            }
            val origin = 5_000L
            val typed = "これは生成側の字幕。そのまま残す。"
            val source = Cue(origin, origin + pcm.size / 16, typed)
            val group = SampleSpan(origin * 16, origin * 16 + pcm.size)
            val timed = ChronosWhisperTiming.apply(source, group, payload)
            check(timed == source.copy(startMs = origin + 10 * onsets[0]))
            check(ChronosWhisperTiming.apply(source, group, byteArrayOf()) == source)
            report.putString("stream", "\nPASS: real Android DTW onsets ${onsets.joinToString()}cs; ${timed.startMs}ms onset; original text/end unchanged.\n")
            finish(Activity.RESULT_OK, report)
        } catch (failure: Throwable) {
            report.putString("stream", "\nFAIL: ${failure.stackTraceToString()}\n")
            finish(Activity.RESULT_CANCELED, report)
        }
    }
}
