package com.studiosubtitle

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp

/** Both export tracks always belong to the same local project. */
@Composable
internal fun StudioTranslationActions(
    hasJapanese: Boolean, english: StudioEnglishTrack?, stale: Boolean,
    enabled: Boolean, issue: StudioEnglishIssue?, onRetry: () -> Unit,
    onSaveJapanese: () -> Unit, onTranslate: () -> Unit,
    onSaveEnglish: () -> Unit, onPreviewEnglish: () -> Unit, onOptions: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("SUBTITLE TRACKS", color = StudioBlue, fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelSmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            EditorButton("Save Japanese SRT", modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                enabled = enabled && hasJapanese, onClick = onSaveJapanese)
            EditorButton(if (english != null && stale) "Update English" else "Translate to English",
                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                enabled = enabled && hasJapanese && issue == null, primary = hasJapanese && issue == null && (english == null || stale),
                onClick = onTranslate)
        }
        if (issue != null) {
            Text(issue.notice + " Translation and English export are paused. You can still save the Japanese.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            Text("Retry after storage is available. If needed, restore a project backup from Export as a separate project.",
                color = StudioMuted, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onRetry, enabled = enabled) { Text("Retry reading English") }
        } else if (english != null) {
            Text(if (stale) "Japanese changed. The earlier English track is kept separately."
                else "English · ${english.cues.size} cues · saved in this project",
                color = if (stale) MaterialTheme.colorScheme.tertiary else StudioMuted,
                style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EditorButton(if (stale) "Save previous English SRT" else "Save English SRT",
                    modifier = Modifier.weight(1f).heightIn(min = 44.dp), enabled = enabled, onClick = onSaveEnglish)
                TextButton(onClick = onPreviewEnglish) { Text("View English") }
            }
        } else if (hasJapanese) {
            Text("Uses the saved Japanese lines. No audio is transcribed again.", color = StudioMuted,
                style = MaterialTheme.typography.bodySmall)
        }
        if (hasJapanese) TextButton(onClick = onOptions, enabled = enabled) { Text("Translation settings") }
    }
}
