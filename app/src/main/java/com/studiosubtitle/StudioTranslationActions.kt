package com.studiosubtitle

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp

/** Both export tracks always belong to the same local project. */
@Composable
internal fun StudioTranslationActions(
    hasJapanese: Boolean, english: StudioEnglishTrack?, stale: Boolean,
    enabled: Boolean, issue: StudioEnglishIssue?, onRetry: () -> Unit,
    onSaveReadable: (() -> Unit)?, onSaveLastOpened: (() -> Unit)?, onSaveJapanese: () -> Unit, onTranslate: () -> Unit,
    onSaveEnglish: () -> Unit, onPreviewEnglish: () -> Unit, onOptions: () -> Unit,
) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("SUBTITLE TRACKS", color = StudioBlue, fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelSmall)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            // This label identifies which of the project's tracks is being saved. Keep the
            // whole label readable in its available column, including at larger font scales.
            OutlinedButton(
                onClick = onSaveJapanese, enabled = enabled && hasJapanese,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                shape = RoundedCornerShape(9.dp), border = BorderStroke(1.dp, StudioStroke),
                colors = ButtonDefaults.outlinedButtonColors(containerColor = StudioRaised,
                    contentColor = StudioInk, disabledContainerColor = StudioRaised, disabledContentColor = StudioDim),
                contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text("Save Japanese SRT", style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
            }
            EditorButton(if (english != null && stale) "Update English" else "Translate to English",
                modifier = Modifier.weight(1f).heightIn(min = 44.dp),
                enabled = enabled && hasJapanese && issue == null, primary = hasJapanese && issue == null && (english == null || stale),
                onClick = onTranslate)
        }
        if (issue != null) {
            Text(issue.notice + " Studio won’t replace it or export it as the saved track. You can still save the Japanese.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
            TextButton(onClick = onRetry, enabled = enabled) { Text("Retry reading English") }
            if (onSaveReadable != null) {
                Text("One readable version can be copied to a separate SRT without picking a winner or repairing the project.",
                    color = StudioMuted, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onSaveReadable, enabled = enabled) { Text("Save readable English copy") }
            }
            if (onSaveLastOpened != null) {
                Text("The last English you opened is still in memory. Save a copy before retrying or leaving this project.",
                    color = StudioMuted, style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = onSaveLastOpened, enabled = enabled) { Text("Save last opened English copy") }
            }
            Text("If needed, restore a project backup from Export as a separate project.",
                color = StudioMuted, style = MaterialTheme.typography.bodySmall)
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
