package com.studiosubtitle

import kotlinx.coroutines.CancellationException
import java.io.File

internal interface SavedTrackTranslator {
    val modelName: String
    fun isReady(dir: File): Boolean
    fun canCheckLocal(dir: File): Boolean = isReady(dir)
    fun needsReplacement(dir: File): Boolean = false
    fun translate(model: File, source: List<Cue>, contextLines: Int,
                  checkCancelled: () -> Unit, progress: (Int, Int) -> Unit): List<Cue>
}

/** Dedicated text-only inference; media and the speech recognizer are never opened here. */
internal object StudioTextTranslator : SavedTrackTranslator {
    override val modelName get() = StudioTranslationModel.file.name
    override fun isReady(dir: File) = StudioInstalledTranslation.stateIn(dir) == StudioInstalledTranslation.State.VERIFIED
    override fun canCheckLocal(dir: File) = StudioInstalledTranslation.canCheck(dir)
    override fun needsReplacement(dir: File) = StudioInstalledTranslation.stateIn(dir) == StudioInstalledTranslation.State.DAMAGED
    private val loadNative by lazy { System.loadLibrary("studiosubtitle_translate") }

    override fun translate(
        model: File,
        source: List<Cue>,
        contextLines: Int,
        checkCancelled: () -> Unit,
        progress: (Int, Int) -> Unit,
    ): List<Cue> {
        return StudioInstalledTranslation.withVerified(model, checkCancelled) { descriptor ->
            decodeVerified(StudioTranslationModel.file.name, descriptor, source, contextLines, checkCancelled, progress)
        }
    }

    private fun decodeVerified(name: String, descriptor: Int, source: List<Cue>, contextLines: Int,
        checkCancelled: () -> Unit, progress: (Int, Int) -> Unit): List<Cue> {
        loadNative
        val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
        val control = NativeDecodeControl {
            try { checkCancelled(); false }
            catch (_: CancellationException) { true }
        }
        val handle = nativeOpenVerified(name, threads, descriptor, control)
        if (handle == 0L) {
            checkCancelled() // An interrupted model load is not a damaged model or decoder failure.
            error("Could not open the local translation model.")
        }
        try {
            // Cover a Stop racing with a successful native return, inside the handle's lifetime guard.
            checkCancelled()
            return StudioTranslation.translateCues(source, contextLines, checkCancelled, progress) { request ->
                val bytes = nativeTranslate(handle, StudioTranslation.hunyuanPrompt(request).toByteArray(Charsets.UTF_8),
                    control)
                checkCancelled()
                bytes
            }
        } finally {
            nativeClose(handle)
        }
    }

    private external fun nativeOpenVerified(modelName: String, threads: Int, descriptor: Int, control: NativeDecodeControl): Long
    private external fun nativeTranslate(handle: Long, promptUtf8: ByteArray, control: NativeDecodeControl?): ByteArray
    private external fun nativeClose(handle: Long)
}
