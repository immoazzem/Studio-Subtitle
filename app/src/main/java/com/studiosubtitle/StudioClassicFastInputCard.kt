package com.studiosubtitle

import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Explicit debug diagnostics; no normal preset or subtitle export. */
@Composable
internal fun StudioClassicFastInputCard(enabled: Boolean,
    onConfirm: (StudioClassicFastPlan.Sensitivity) -> Unit,
    onRunQa: (StudioClassicFastPlan.Sensitivity) -> Unit,
    qaStatus:String?=null,qaRawText:String?=null) {
    var confirm by remember { mutableStateOf(false) }
    var raw by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(StudioClassicFastPlan.defaultSensitivity) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text("Classic Fast · debug QA", style = MaterialTheme.typography.titleSmall)
            Text("Check Semantic scenes or run raw Japanese recognition per scene. Fast subtitle export is not available.",
                style = MaterialTheme.typography.bodySmall)
            TextButton(enabled = enabled, onClick = { raw = false; confirm = true }) { Text("Check Fast audio") }
            OutlinedButton(enabled = enabled, onClick = { raw = true; confirm = true }, modifier=Modifier.fillMaxWidth()) {
                Text("Run raw Fast QA")
            }
            if (qaStatus != null) Text(qaStatus, style=MaterialTheme.typography.bodySmall)
            if (!qaRawText.isNullOrBlank()) Text(qaRawText, style=MaterialTheme.typography.bodySmall)
        }
    }
    if (confirm) AlertDialog(onDismissRequest = { confirm = false },
        title = { Text(if(raw) "Run Classic Fast raw QA?" else "Check Classic Fast input?") },
        text = { Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(if(raw) "For clips up to 2 minutes. Requires the existing verified large-v2 model (no large download). If needed only the pinned 1.25 MB speech detector and 2.20 MB silence detector download. Raw Japanese is kept per scene; unfinished text, timing and Japanese cleanup remain gated. Existing subtitles are never changed."
                else "For clips up to 2 minutes. If needed, this downloads only the 1.25 MB pinned speech detector, not a recognition model. Semantic scene analysis and input planning run on-device; existing subtitles will not change.")
            for (s in StudioClassicFastPlan.Sensitivity.entries) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    RadioButton(selected = selected == s, onClick = { selected = s })
                    val name = s.name.lowercase(java.util.Locale.ROOT).replaceFirstChar { it.titlecase(java.util.Locale.ROOT) }
                    Text(if (s == StudioClassicFastPlan.defaultSensitivity) "$name (desktop CLI default)" else name)
                }
            }
        } },
        confirmButton = { TextButton(enabled = enabled, onClick = { confirm = false; if(raw)onRunQa(selected)else onConfirm(selected) }) {
            Text(if(raw) "Run raw QA" else "Check audio")
        } },
        dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } })
}
