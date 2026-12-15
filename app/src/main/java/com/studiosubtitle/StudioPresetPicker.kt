package com.studiosubtitle

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun StudioPresetPicker(
    state: StudioState,
    onPreset: (StudioPreset) -> Unit,
    onSensitivity: (NativeSensitivity) -> Unit,
    onSecondPreset: (StudioPreset?) -> Unit,
    onSecondSensitivity: (NativeSensitivity) -> Unit,
    onMergeStrategy: (EnsembleMerge.Strategy) -> Unit,
    onSaveNamed: (String) -> String?,
    onLoadNamed: (StudioSavedPreset) -> Unit,
    onDismiss: () -> Unit,
) {
    var second by remember { mutableStateOf(false) }
    var mergeMenu by remember { mutableStateOf(false) }
    var savedMenu by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var name by remember { mutableStateOf("") }
    var saveError by remember { mutableStateOf<String?>(null) }
    val editingSecond = second && state.secondPreset != null
    val selectedPreset = if (editingSecond) state.secondPreset else state.preset
    val selectedSensitivity = if (editingSecond) state.secondSensitivity else state.sensitivity
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Transcription presets") },
        text = {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(onClick = { name = ""; saveError = null; saving = true }) { Text("Save current") }
                    if (state.savedPresets.isNotEmpty()) Box {
                        TextButton(onClick = { savedMenu = true }) { Text("Load saved") }
                        DropdownMenu(expanded = savedMenu, onDismissRequest = { savedMenu = false }) {
                            state.savedPresets.forEach { preset ->
                                DropdownMenuItem(text = { Text(preset.label) }, onClick = {
                                    onLoadNamed(preset)
                                    second = false
                                    savedMenu = false
                                })
                            }
                        }
                    }
                }
                if (saving) {
                    OutlinedTextField(value = name, onValueChange = { name = it; saveError = null },
                        label = { Text("Preset name") }, singleLine = true, isError = saveError != null,
                        supportingText = { saveError?.let { Text(it) } })
                    Row {
                        TextButton(onClick = {
                            saveError = onSaveNamed(name)
                            if (saveError == null) saving = false
                        }) { Text("Save preset") }
                        TextButton(onClick = { saving = false }) { Text("Cancel") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !editingSecond, onClick = { second = false }, label = { Text("Pass 1") })
                    FilterChip(selected = editingSecond, onClick = {
                        if (state.secondPreset == null) onSecondPreset(if (state.preset == StudioPreset.KotobaQ5) StudioPreset.TurboQ8 else StudioPreset.KotobaQ5)
                        second = true
                    }, label = { Text(if (state.secondPreset == null) "Add pass 2" else "Pass 2") })
                }
                if (state.secondPreset != null) {
                    Box {
                        TextButton(onClick = { mergeMenu = true }) { Text("Merge: " + state.mergeStrategy.id) }
                        DropdownMenu(expanded = mergeMenu, onDismissRequest = { mergeMenu = false }) {
                            EnsembleMerge.Strategy.entries.forEach { strategy ->
                                DropdownMenuItem(text = { Text(strategy.id) }, onClick = {
                                    onMergeStrategy(strategy)
                                    mergeMenu = false
                                })
                            }
                        }
                    }
                    TextButton(onClick = { second = false; onSecondPreset(null) }) { Text("Remove pass 2") }
                    Text("Passes run one after the other using Android models only. This is not the default desktop pairing.",
                        style = MaterialTheme.typography.bodySmall)
                }
                Text("Speech sensitivity", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    NativeSensitivity.entries.forEach { profile ->
                        FilterChip(selected = selectedSensitivity == profile,
                            onClick = { if (editingSecond) onSecondSensitivity(profile) else onSensitivity(profile) },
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
                        val selected = selectedPreset == preset
                        OutlinedCard(onClick = { if (editingSecond) onSecondPreset(preset) else onPreset(preset) }, modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.fillMaxWidth().padding(9.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                                Column(Modifier.weight(1f)) {
                                    Text(preset.label + " · " + preset.format, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
                                    Text(preset.sizeMb.toString() + " MB · FireRedVAD",
                                        style = MaterialTheme.typography.labelSmall)
                                    if (preset == StudioPreset.AnimeQ5) Text(
                                        "Converted anime weights; speech-group timing. Not desktop parity.",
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
                Text("Qwen3 ChronosJAV, classic Balanced/Fidelity/Fast/Faster, Transformers, " +
                    "and other GGUF engines. These are not selectable.",
                    style = MaterialTheme.typography.bodySmall)
                Text("These Android recipes use fixed analysis windows instead of the original desktop semantic scenes.",
                    style = MaterialTheme.typography.bodySmall)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}
