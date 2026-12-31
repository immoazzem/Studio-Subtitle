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
        fun detail(p: StudioPreset, sensitivity: NativeSensitivity): String =
            if (p == StudioPreset.TinyAsrJapanese) p.detectorLabel else sensitivity.name
        val second = settings.secondPreset?.let { " / " + it.label + " (" + detail(it, settings.secondSensitivity) + ")" } ?: ""
        title = base() + "Job: $kind\nPasses: " + settings.preset.label + " (" + detail(settings.preset, settings.sensitivity) + ")" + second + "\n"
        if (settings.preset.recipe.isChronos || settings.secondPreset?.recipe?.isChronos == true) {
            title += if (settings.chronosAlign) "ChronosJAV timing: wav2vec2-ja with VAD fallback\n" else "ChronosJAV timing: VAD-only\n"
        }
        persist()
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
        val log = prefs.getString("latest", null) ?: (base() + "No debug run has been recorded yet.")
        val runningFrom = start
        return if (runningFrom != null && (state.backgroundWork || state.downloading)) {
            log + "\nAt copy: " + debugElapsed(SystemClock.elapsedRealtime() - runningFrom) +
                " elapsed; stage progress " + debugPercent(state.progress)
        } else log
    }

    private fun persist() {
        prefs.edit().putString("latest", title + events.joinToString("\n")).apply()
    }
}

internal fun copyStudioDebugLog(context: Context, log: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Studio Subtitle debug log", log))
    if (Build.VERSION.SDK_INT < 33) Toast.makeText(context, "Debug log copied", Toast.LENGTH_SHORT).show()
}
