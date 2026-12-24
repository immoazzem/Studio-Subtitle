package com.studiosubtitle

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Deliberately separate from Pipeline presets: this route is opt-in and single-project only. */
@Composable
internal fun StudioClassicPreviewCard(enabled: Boolean, onRun: () -> Unit, onRunLong: () -> Unit,
                                      onRunBalanced: (() -> Unit)? = null) {
    val supported = remember { StudioClassicCt2.available }
    var confirm by remember { mutableStateOf(false) }
    var confirmLong by remember { mutableStateOf(false) }
    var confirmBalanced by remember { mutableStateOf(false) }
    if (!supported) return
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Classic CT2 Tiny preview", style = MaterialTheme.typography.titleSmall)
            Text("Experimental · Japanese clips up to 30 seconds. Standard transcription is unchanged.",
                style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { confirm = true }, enabled = enabled) { Text("Try Classic preview") }
            Text("Long preview · Over 30 seconds, up to 2 minutes. Keeps audio if stopped.",
                style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { confirmLong = true }, enabled = enabled) { Text("Try Classic long preview") }
            if (onRunBalanced != null) {
                Text("Debug only · Classic Balanced large-v2 QA · up to 2 minutes. Device inference is unverified.",
                    style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { confirmBalanced = true }, enabled = enabled) { Text("Try Balanced QA") }
            }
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
    if (confirmLong) {
        val bytes = StudioClassicCt2Model.assets.sumOf { it.bytes } + StudioClassicSileroAssets.bytes
        val mb = (bytes + 999_999L) / 1_000_000L
        AlertDialog(onDismissRequest = { confirmLong = false },
            title = { Text("Try Classic long preview?") },
            text = { Text("Runs on your device and saves Japanese subtitles only when timing is complete. If neither model is cached, confirming downloads about $mb MB. It never uploads your audio or trims your clip.") },
            confirmButton = { TextButton(enabled = enabled, onClick = { confirmLong = false; onRunLong() }) { Text("Run long preview") } },
            dismissButton = { TextButton(onClick = { confirmLong = false }) { Text("Cancel") } })
    }
    if (confirmBalanced && onRunBalanced != null) {
        val bytes = StudioClassicBalancedModel.assets.sumOf { it.bytes } + StudioClassicSileroAssets.bytes
        val mb = (bytes + 999_999L) / 1_000_000L
        AlertDialog(onDismissRequest = { confirmBalanced = false },
            title = { Text("Try Classic Balanced QA?") },
            text = { Text("Unverified Android trial. If models are absent, this may download about $mb MB. It checks available memory before download and processing, uses only on-device speech recognition, never trims audio or saves incomplete timing, and does not fall back to Tiny.") },
            confirmButton = { TextButton(enabled = enabled, onClick = { confirmBalanced = false; onRunBalanced() }) { Text("Run Balanced QA") } },
            dismissButton = { TextButton(onClick = { confirmBalanced = false }) { Text("Cancel") } })
    }
}
