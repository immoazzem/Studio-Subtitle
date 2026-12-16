package com.studiosubtitle

import android.app.Activity
import android.app.Instrumentation
import android.os.Bundle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

class StudioCombinedTimingSmoke : Instrumentation() {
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
            val origin = 5_000L
            val firstText = "多くの場合、海外のギャップイヤーコースに入学することで、"
            val secondText = "帰国後に実際に大学に進学しやすくなります。"
            val typed = firstText + secondText
            val source = Cue(origin, origin + pcm.size / 16, typed)
            val group = SampleSpan(origin * 16, origin * 16 + pcm.size)
            val align = cls.getDeclaredMethod("nativeAlignJapanese", String::class.java,
                FloatArray::class.java, ByteArray::class.java, Int::class.javaPrimitiveType).apply { isAccessible = true }
            val clear = cls.getDeclaredMethod("nativeClearJapaneseAlignerCache").apply { isAccessible = true }
            val alignment = try {
                align.invoke(NativeAsr, File(targetContext.filesDir, "wav2vec2-large-xlsr-53-japanese-q4_k.gguf").absolutePath,
                    pcm, typed.toByteArray(Charsets.UTF_8), 4) as? ByteArray ?: error("No native aligned payload")
            } finally {
                clear.invoke(NativeAsr)
            }
            val aligned = ChronosAlignment.prepareCombined(source, group, alignment)
            check(aligned.isNotEmpty() && aligned.joinToString("") { it.text } == typed) {
                "Real aligned Japanese units do not reconstruct the generator text"
            }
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
            val timed = ChronosCombinedTiming.apply(source, group, aligned, payload, dropNonverbal = true)
            check(timed.map { it.text } == listOf(firstText, secondText)) { "Wrong combined split: $timed" }
            check(timed[0].endMs == timed[1].startMs && timed[1].endMs == source.endMs)
            check(abs(timed[1].startMs - (origin + 5660)) <= 120)
            check(timed.joinToString("") { it.text } == source.text)
            val unsplit = ChronosCombinedTiming.apply(source, group, aligned, byteArrayOf(), dropNonverbal = true)
            check(unsplit.single().text == typed && unsplit.single().endMs == source.endMs)
            report.putString("stream", "\nPASS: real Android combined timing onsets ${onsets.joinToString()}cs; exact Japanese split at ${timed[1].startMs}ms; VAD end held.\n")
            finish(Activity.RESULT_OK, report)
        } catch (failure: Throwable) {
            report.putString("stream", "\nFAIL: ${failure.stackTraceToString()}\n")
            finish(Activity.RESULT_CANCELED, report)
        }
    }
}
