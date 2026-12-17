package com.studiosubtitle

import java.util.Locale

/** A separate file, never an edit of the project, original recognizer output or translation. */
internal object StudioClassicCleanedExport {
    fun prepare(raw: List<Cue>, hallucination: (String) -> String, check: () -> Unit = {}): StudioEditorExport? {
        check()
        val rows = raw.mapIndexed { i, cue ->
            ClassicTimingStage.Row(i + 1, cue.startMs, cue.endMs, cue.text, "")
        }
        val cleaned = ClassicCleanupStages.clean(rows, hallucination,
            { ClassicCuratedRepetition.clean(it, check).text }, check)
        check()
        if (cleaned.isEmpty()) return null
        // Keep upstream order, including retimed overlaps. This is not the editable-track writer.
        val body = cleaned.mapIndexed { i, row ->
            "${i + 1}\n${time(row.start)} --> ${time(row.end)}\n${row.text}"
        }.joinToString("\n\n", postfix = "\n")
        return StudioEditorExport("srt", "application/x-subrip", body)
    }

    private fun time(ms: Long): String = String.format(Locale.ROOT, "%02d:%02d:%02d,%03d",
        ms / 3_600_000, ms / 60_000 % 60, ms / 1_000 % 60, ms % 1_000)
}
