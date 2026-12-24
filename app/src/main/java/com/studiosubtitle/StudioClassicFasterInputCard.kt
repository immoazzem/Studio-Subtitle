package com.studiosubtitle

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun StudioClassicFasterInputCard(enabled: Boolean, onConfirm: () -> Unit,
    onRunQa: (() -> Unit)? = null, qaStatus: String? = null, qaRawText: String? = null) {
    var confirm by remember { mutableStateOf(false) }
    var confirmQa by remember { mutableStateOf(false) }
    var showRaw by remember { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Classic Faster · debug QA", style = MaterialTheme.typography.titleSmall)
            Text("Inspect the input speech plan or keep a raw diagnostic. Faster subtitle export is not available yet.",
                style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = enabled, onClick = { confirm = true }) { Text("Check Faster audio") }
            if (onRunQa != null) {
                TextButton(enabled = enabled, onClick = { confirmQa = true }) { Text("Run raw Faster QA") }
            }
            if (qaStatus != null) Text("Last stored QA: " + qaStatus, style = MaterialTheme.typography.bodySmall)
            if (!qaRawText.isNullOrEmpty()) {
                TextButton(enabled = true, onClick = { showRaw = true }) { Text("Show raw Japanese QA") }
            }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Check this audio for Classic Faster?") },
        text = { Text("For clips up to 2 minutes. If needed, this downloads the 1.25 MB speech detector, not the recognition model. It runs on your phone, does not trim audio, and never creates or changes subtitles.") },
        confirmButton = { TextButton(enabled = enabled, onClick = { confirm = false; onConfirm() }) { Text("Check audio") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
    if (confirmQa && onRunQa != null) AlertDialog(onDismissRequest = { confirmQa = false },
        title = { Text("Run raw Faster QA?") },
        text = { Text("Debug-only, on-device diagnostic for clips up to 2 minutes. Requires the existing verified shared large-v2 cache and enough memory. No large model download. If needed, up to 3.45 MB of separate pinned speech detectors may download. Raw Japanese and exact token data are kept in a separate private diagnostic, never published as subtitles. Pause and cancel take effect at stage checkpoints; a native decoder call may take time to return. Handset inference is not yet verified.") },
        confirmButton = { TextButton(enabled = enabled, onClick = { confirmQa = false; onRunQa() }) { Text("Run raw QA") } },
        dismissButton = { TextButton(onClick = { confirmQa = false }) { Text("Cancel") } })
    if (showRaw && !qaRawText.isNullOrEmpty()) AlertDialog(onDismissRequest = { showRaw = false },
        title = { Text("Raw Japanese · QA only") },
        text = { Column(Modifier.heightIn(max = 380.dp).verticalScroll(rememberScrollState())) { Text(qaRawText) } },
        confirmButton = { TextButton(onClick = { showRaw = false }) { Text("Close") } })
}
