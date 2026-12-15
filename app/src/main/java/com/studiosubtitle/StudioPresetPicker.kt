package com.studiosubtitle

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun StudioPresetPicker(
    state: StudioState,
    onPreset: (StudioPreset) -> Unit,
    onSensitivity: (NativeSensitivity) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Transcription presets") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Speech sensitivity", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    NativeSensitivity.entries.forEach { profile ->
                        FilterChip(selected = state.sensitivity == profile, onClick = { onSensitivity(profile) },
                            label = { Text(profile.name, style = MaterialTheme.typography.labelSmall) })
                    }
                }
                Text("Sensitivity changes how readily FireRed detects quiet speech.",
                    style = MaterialTheme.typography.bodySmall)
                HorizontalDivider(Modifier.padding(vertical = 5.dp))
                Text("Android model choices", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                StudioPreset.entries.groupBy { it.recipe }.forEach { (_, presets) ->
                    Text(presets.first().label.substringBefore(" v2").substringBefore(" v3"),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 4.dp))
                    presets.forEach { preset ->
                        val selected = state.preset == preset
                        OutlinedCard(onClick = { onPreset(preset) }, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth().padding(9.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(preset.label + " · " + preset.format, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                                    Text(preset.sizeMb.toString() + " MB · FireRedVAD",
                                        style = MaterialTheme.typography.labelSmall)
                                }
                                if (selected) Text("Selected", color = MaterialTheme.colorScheme.primary,
                                    style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 5.dp))
                Text("Not ported to Android", style = MaterialTheme.typography.titleSmall)
                Text("Anime-whisper and Qwen3 ChronosJAV, classic Balanced/Fidelity/Fast/Faster, Transformers, " +
                    "other GGUF engines, and two-pass Ensemble. These are not selectable.",
                    style = MaterialTheme.typography.bodySmall)
                Text("These three Android recipes use fixed analysis windows instead of the original desktop semantic scenes.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
