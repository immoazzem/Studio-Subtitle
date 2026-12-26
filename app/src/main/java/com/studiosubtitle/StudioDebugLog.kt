package com.studiosubtitle

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.widget.Toast
import java.util.Locale
import kotlin.math.roundToInt

internal fun debugElapsed(ms: Long): String = String.format(Locale.ROOT, "%.1f s", ms.coerceAtLeast(0) / 1000.0)

internal fun debugPercent(fraction: Float?): String =
    fraction?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)?.let { (it * 100).roundToInt().toString() + "%" }
        ?: "not measured"

/** A file action supplies only this fixed label to shareable diagnostics, never its URI or title. */
internal enum class StudioLocalOperation(val label: String) {
    READ_AUDIO_TRACKS("Reading audio tracks"),
    READ_SUBTITLES("Reading subtitles"),
    OPEN_PROJECT("Opening project"),
    SAVE_ENGLISH_SRT("Saving English SRT"),
    READ_ENGLISH("Reading saved English"),
    SAVE_MEDIA_EDITS("Saving media cue edits"),
    SAVE_SRT_EDIT("Saving imported SRT cue edits"),
    READ_SRT_EDIT("Reading imported SRT edit draft"),
    DISCARD_SRT_EDIT("Discarding imported SRT edit draft"),
    READ_MEDIA_EDIT("Reading media edit draft"),
    DISCARD_MEDIA_EDIT("Discarding media edit draft"),
    DELETE_SAVED_WAV("Deleting saved WAV"),
    SAVE_AUDIO("Saving audio"),
    EXPORT_SUBTITLES("Exporting subtitles"),
    BACK_UP_PROJECT("Backing up subtitle project"),
    RESTORE_PROJECT("Restoring subtitle project"),
    CLEAN_RAW_JAPANESE("Cleaning raw Japanese subtitles"),
    SAVE_RAW_JAPANESE("Saving raw Japanese SRT"),
    CLEAR_CACHED_AUDIO("Clearing cached audio")
}

/** Provider exceptions may contain paths or document contents in their message, cause, or class names. */
private fun localFailureCategory(error: Throwable): String = when (error) {
    is java.io.FileNotFoundException -> "FileNotFoundException"
    is java.io.IOException -> "IOException"
    is SecurityException -> "SecurityException"
    is IllegalArgumentException -> "IllegalArgumentException"
    is IllegalStateException -> "IllegalStateException"
    is UnsatisfiedLinkError -> "UnsatisfiedLinkError"
    is LinkageError -> "LinkageError"
    else -> "Exception"
}

/** Only internally generated stages, model labels, durations and exception types belong here. */
internal class StudioDebugLog(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("studio_diagnostics_v1", Context.MODE_PRIVATE)
    private var start: Long? = null
    private var currentStage: String? = null
    private var title = base()
    private val events = ArrayDeque<String>()

    private fun base(): String {
        val version = runCatching {
            app.packageManager.getPackageInfo(app.packageName, 0).versionName ?: "unknown"
        }.getOrDefault("unknown")
        return "Studio Subtitle debug log • $version\n" +
            "Android API ${Build.VERSION.SDK_INT} · CPU threads available ${Runtime.getRuntime().availableProcessors()}\n" +
            "No media, source filenames, file paths or subtitle text included.\n"
    }

    @Synchronized
    fun begin(kind: String, settings: StudioState) {
        start = SystemClock.elapsedRealtime()
        currentStage = null
        events.clear()
        val second = settings.secondPreset?.let { " / " + it.label + " (" + settings.secondSensitivity.name + ")" } ?: ""
        title = base() + "Job: $kind\nPasses: " + settings.preset.label + " (" + settings.sensitivity.name + ")" + second + "\n"
        if (settings.preset.recipe.isChronos || settings.secondPreset?.recipe?.isChronos == true) {
            title += if (settings.chronosAlign) "ChronosJAV timing: wav2vec2-ja with VAD fallback\n" else "ChronosJAV timing: VAD-only\n"
        }
        persist(newJob = true)
    }

    /** Called on the IO worker before the local error becomes visible. Preserve the preceding pipeline
     * report, and keep only one local failure. A successful lightweight open must not clobber either. */
    @Synchronized
    fun localFailure(operation: StudioLocalOperation, elapsedMs: Long, error: Throwable) {
        val entry = "Last local failure: " + operation.label + "\n[" + debugElapsed(elapsedMs) +
            "] Failed: " + localFailureCategory(error)
        prefs.edit().putString("local_failure", entry).commit()
    }

    @Synchronized
    fun phase(stage: String) {
        if (start == null || currentStage == stage) return
        currentStage = stage
        note(stage)
    }

    @Synchronized
    fun note(detail: String) {
        val began = start ?: return
        events.addLast("[" + debugElapsed(SystemClock.elapsedRealtime() - began) + "] " + detail)
        if (events.size > 80) events.removeFirst()
        persist()
    }

    @Synchronized
    fun finish(outcome: String) {
        note(outcome)
        start = null
        currentStage = null
    }

    @Synchronized
    fun copyText(state: StudioState): String {
        val previous = prefs.getString("latest", null)
        val failure = prefs.getString("local_failure", null)
        // Keep the share boundary separate from state.error, jobTrace, project data and live captions.
        val log = when {
            failure == null -> previous ?: (base() + "No debug run has been recorded yet.")
            previous == null -> base() + failure
            else -> previous + "\n\n" + failure
        }
        val runningFrom = start
        return if (runningFrom != null && (state.backgroundWork || state.downloading)) {
            log + "\nAt copy: " + debugElapsed(SystemClock.elapsedRealtime() - runningFrom) +
                " elapsed; stage progress " + debugPercent(state.progress)
        } else log
    }

    private fun persist(newJob: Boolean = false) {
        val update = prefs.edit().putString("latest", title + events.joinToString("\n"))
        if (newJob) update.remove("local_failure")
        update.apply()
    }
}

internal fun copyStudioDebugLog(context: Context, log: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Studio Subtitle debug log", log))
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Debug log copied", Toast.LENGTH_SHORT).show()
}
