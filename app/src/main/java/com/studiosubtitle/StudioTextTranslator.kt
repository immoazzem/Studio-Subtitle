package com.studiosubtitle

import kotlinx.coroutines.CancellationException
import java.io.File

/** Dedicated text-only inference; media and the speech recognizer are never opened here. */
internal object StudioTextTranslator {
    private val loadNative by lazy { System.loadLibrary("studiosubtitle_translate") }

    fun translate(
        model: File,
        source: List<Cue>,
        contextLines: Int,
        checkCancelled: () -> Unit,
        progress: (Int, Int) -> Unit,
    ): List<Cue> {
        checkCancelled()
        loadNative
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val handle = nativeOpen(model.absolutePath, threads)
        check(handle != 0L) { "Could not open the local translation model." }
        try {
            return StudioTranslation.translateCues(source, contextLines, checkCancelled, progress) { request ->
                val bytes = nativeTranslate(handle, StudioTranslation.hunyuanPrompt(request).toByteArray(Charsets.UTF_8),
                    NativeDecodeControl {
                        try { checkCancelled(); false }
                        catch (_: CancellationException) { true }
                    })
                checkCancelled()
                bytes
            }
        } finally {
            nativeClose(handle)
        }
    }

    private external fun nativeOpen(modelPath: String, threads: Int): Long
    private external fun nativeTranslate(handle: Long, promptUtf8: ByteArray, control: NativeDecodeControl?): ByteArray
    private external fun nativeClose(handle: Long)
}
