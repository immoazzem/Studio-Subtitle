package com.studiosubtitle

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Explicit diagnostic; no raw decoder or subtitle export is exposed yet. */
@Composable
internal fun StudioClassicFastInputCard(enabled: Boolean,
    onConfirm: (StudioClassicFastPlan.Sensitivity) -> Unit) {
    var confirm by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(StudioClassicFastPlan.defaultSensitivity) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Classic Fast · input check", style = MaterialTheme.typography.titleSmall)
            Text("Check Semantic scenes and scene-local speech windows. Fast subtitle export is not available.",
                style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = enabled, onClick = { confirm = true }) { Text("Check Fast audio") }
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text("Check Classic Fast input?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("For clips up to 2 minutes. If needed, this downloads only the 1.25 MB pinned speech detector, not a recognition model. Semantic scene analysis and input planning run on-device; existing subtitles will not change.")
            for (s in StudioClassicFastPlan.Sensitivity.entries) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    RadioButton(selected = selected == s, onClick = { selected = s })
                    val name = s.name.lowercase(java.util.Locale.ROOT).replaceFirstChar { it.titlecase(java.util.Locale.ROOT) }
                    Text(if (s == StudioClassicFastPlan.defaultSensitivity) "$name (desktop CLI default)" else name)
                }
            }
        } },
        confirmButton = { TextButton(enabled = enabled, onClick = { confirm = false; onConfirm(selected) }) { Text("Check audio") } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}
