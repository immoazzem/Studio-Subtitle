package com.studiosubtitle

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Deliberately separate from Pipeline presets: this route is opt-in and single-project only. */
@Composable
internal fun StudioClassicPreviewCard(enabled: Boolean, onRun: () -> Unit) {
    val supported = remember { StudioClassicCt2.available }
    var confirm by remember { mutableStateOf(false) }
    if (!supported) return
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Classic CT2 Tiny preview", style = MaterialTheme.typography.titleSmall)
            Text("Experimental · Japanese clips up to 30 seconds. Standard transcription is unchanged.",
                style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { confirm = true }, enabled = enabled) { Text("Try Classic preview") }
        }
    }
    if (confirm) {
        val bytes = StudioClassicCt2Model.assets.sumOf { it.bytes }
        val mb = (bytes + 999_999L) / 1_000_000L
        AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("Try Classic CT2 Tiny?") },
            text = { Text("If the model isn’t cached, this downloads about $mb MB. Speech processing stays on your device. The preview never trims a clip or saves unfinished timing.") },
            confirmButton = { TextButton(enabled = enabled, onClick = { confirm = false; onRun() }) { Text("Run preview") } },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
    }
}
