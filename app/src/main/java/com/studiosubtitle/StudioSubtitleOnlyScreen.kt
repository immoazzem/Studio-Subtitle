package com.studiosubtitle

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

/** Text-only project surface: never hands a subtitle document to the media player. */
@Composable
internal fun StudioSubtitleOnlyScreen(
    project: StudioProject,
    cues: List<Cue>,
    enabled: Boolean,
    onBack: () -> Unit,
    saving: Boolean,
    onSaveCue: (Int, Cue, String, (String?) -> Unit) -> Unit,
    onSaveOriginal: (() -> Unit)?,
    translationActions: @Composable () -> Unit,
) {
    var editing by remember(project.id) { mutableStateOf<Int?>(null) }
    LazyColumn(Modifier.fillMaxSize(),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item("subtitle-project") {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("LOCAL SUBTITLE PROJECT", Modifier.weight(1f), color = StudioBlue,
                            fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                        TextButton(enabled = enabled, onClick = onBack) { Text("Projects") }
                    }
                    Text(project.title, maxLines = 2, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.titleLarge)
                    Text("${cues.size} cues · No media needed. Tap a cue to edit its text.",
                        color = StudioMuted, style = MaterialTheme.typography.bodySmall)
                    translationActions()
                    if (onSaveOriginal != null)
                        TextButton(onClick = onSaveOriginal, enabled = enabled) { Text("Save original Japanese SRT") }
                }
            }
        }
        itemsIndexed(cues, key = { i, _ -> i }) { index, cue ->
            OutlinedCard(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button) {
                editing = index
            }) {
                Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("${cue.sourceId ?: (index + 1)}  ${subtitleOnlyClock(cue.startMs)} → ${subtitleOnlyClock(cue.endMs)}",
                        color = StudioBlue, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                    Text(cue.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
    val index = editing
    val cue = index?.let { cues.getOrNull(it) }
    if (index != null && cue != null) {
        var draft by remember(project.id, index) { mutableStateOf(cue.text) }
        var saveError by remember(project.id, index) { mutableStateOf<String?>(null) }
        val valid = studioSubtitleEditTextValid(draft)
        AlertDialog(onDismissRequest = { if (!saving) editing = null },
            title = { Text("Edit cue ${cue.sourceId ?: (index + 1)}") },
            text = {
                OutlinedTextField(draft, { draft = it; saveError = null }, label = { Text("Japanese text") },
                    enabled = enabled && !saving,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 100.dp, max = 260.dp),
                    maxLines = 8, isError = !valid || saveError != null,
                    supportingText = { Text(saveError ?: if (valid) "The cue’s timing stays the same."
                        else "Enter text up to 4,096 bytes.") })
            },
            confirmButton = { TextButton(enabled = enabled && valid && !saving, onClick = {
                saveError = null
                onSaveCue(index, cue, draft) { error ->
                    if (error == null) editing = null else saveError = error
                }
            }) { Text(if (saving) "Saving…" else "Save cue") } },
            dismissButton = { TextButton(enabled = !saving, onClick = { editing = null }) { Text("Cancel") } })
    }
}

private fun subtitleOnlyClock(ms: Long): String = String.format(Locale.ROOT, "%02d:%02d:%02d.%03d",
    ms / 3_600_000, ms / 60_000 % 60, ms / 1_000 % 60, ms % 1_000)
