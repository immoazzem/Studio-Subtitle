package com.studiosubtitle

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

@Composable
internal fun StudioClassicFasterInputCard(enabled: Boolean, onConfirm: () -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Classic Faster · input check", style = MaterialTheme.typography.titleSmall)
            Text("Check how much speech is kept and how it fits into decoder windows. Faster transcription is not available yet.",
                style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = enabled, onClick = { confirm = true }) { Text("Check Faster audio") }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Check this audio for Classic Faster?") },
        text = { Text("For clips up to 2 minutes. If needed, this downloads the 1.25 MB speech detector, not the recognition model. It runs on your phone, does not trim audio, and never creates or changes subtitles.") },
        confirmButton = { TextButton(enabled = enabled, onClick = { confirm = false; onConfirm() }) { Text("Check audio") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}
