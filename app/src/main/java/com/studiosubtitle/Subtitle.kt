package com.studiosubtitle

import java.util.Locale

data class Cue(val startMs: Long, val endMs: Long, val text: String, val sourceId: String? = null)

object Subtitle {
    private fun clock(ms: Long): String = String.format(
        Locale.ROOT, "%02d:%02d:%02d,%03d", ms / 3_600_000, ms / 60_000 % 60,
        ms / 1_000 % 60, ms % 1_000
    )

    fun srt(cues: List<Cue>, preserveRecognizerSpacing: Boolean = false): String =
        render(cues.sortedBy { it.startMs }, preserveRecognizerSpacing, false)

    /** A saved track is a sequence. Overlaps must not reorder it; identifiers are opaque digits. */
    fun projectSrt(cues: List<Cue>, preserveRecognizerSpacing: Boolean = false): String =
        render(cues, preserveRecognizerSpacing, true)

    private fun render(cues: List<Cue>, preserveRecognizerSpacing: Boolean, keepIds: Boolean): String = cues
        .filter { it.startMs >= 0 && it.endMs > it.startMs && it.text.isNotBlank() }
        .mapIndexed { i, cue ->
            val clean = cue.text.replace("\r\n", "\n").replace('\r', '\n')
                .lineSequence().map { if (preserveRecognizerSpacing) it else it.trim() }.filter(String::isNotBlank).joinToString("\n")
            val label = (if (keepIds) cue.sourceId else null) ?: (i + 1).toString()
            label + "\n" + clock(cue.startMs) + " --> " + clock(cue.endMs) + "\n" + clean
        }.joinToString("\n\n", postfix = "\n")
}
