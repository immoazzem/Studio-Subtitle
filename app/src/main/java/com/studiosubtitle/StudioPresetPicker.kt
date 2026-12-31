package com.studiosubtitle

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

@Composable
internal fun StudioPipelineWorkspace(
    state: StudioState,
    onPreset: (StudioPreset) -> Unit,
    onSensitivity: (NativeSensitivity) -> Unit,
    onSecondPreset: (StudioPreset?) -> Unit,
    onSecondSensitivity: (NativeSensitivity) -> Unit,
    onMergeStrategy: (EnsembleMerge.Strategy) -> Unit,
    onSaveNamed: (String) -> String?,
    onLoadNamed: (StudioSavedPreset) -> Unit,
    onChronosDropNonverbal: (Boolean) -> Unit,
    onChronosAlignment: (Boolean) -> Unit,
    onChronosWhisperTiming: () -> Unit,
    onChronosCombinedTiming: () -> Unit,
    onSemanticScenes: (Boolean) -> Unit,
    onAuditokScenes: () -> Unit,
    onModelBackups: () -> Unit,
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
    val canConfigure = !state.running && !state.downloading
    fun choosePreset(preset: StudioPreset) {
        if (editingSecond) onSecondPreset(preset) else onPreset(preset)
    }
    BackHandler(onBack = onDismiss)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 10.dp),
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    PresetStage("STUDIO SUBTITLE / SETTINGS")
                    Text("Pipeline", style = MaterialTheme.typography.headlineMedium)
                }
                TextButton(onClick = onDismiss) { Text("Done") }
            }
            HorizontalDivider()
            Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        PresetStage("CURRENT PIPELINE")
                        Text("Pass 1 · " + state.preset.pipelineLabel(state.sensitivity),
                            style = MaterialTheme.typography.titleSmall)
                        val secondModel = state.secondPreset
                        Text(secondModel?.let { "Pass 2 · " + it.pipelineLabel(state.secondSensitivity) }
                            ?: "Single pass", style = MaterialTheme.typography.bodySmall)
                        if (secondModel != null) Text("Merge · " + state.mergeStrategy.displayName(),
                            style = MaterialTheme.typography.bodySmall)
                        if (state.preset.recipe.isChronos || secondModel?.recipe?.isChronos == true)
                            Text(when {
                                state.chronosAlign && state.chronosWhisperTiming -> "ChronosJAV timing · Alignment + cue splitting"
                                state.chronosAlign -> "ChronosJAV timing · Japanese forced alignment"
                                state.chronosWhisperTiming -> "ChronosJAV timing · Whisper Small"
                                else -> "ChronosJAV timing · VAD-only"
                            },
                                style = MaterialTheme.typography.bodySmall)
                        val detectors = listOfNotNull(state.preset.detectorLabel, secondModel?.detectorLabel).distinct()
                        Text("Japanese audio → " + detectors.joinToString(" + ") + " → local transcription → subtitles",
                            style = MaterialTheme.typography.bodySmall)
                        TextButton(onClick = onModelBackups) { Text("Model backups") }
                    }
                }
                PresetStage("SAVED CONFIGURATIONS")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TextButton(enabled = canConfigure, onClick = { name = ""; saveError = null; saving = true }) { Text("Save current") }
                    if (state.savedPresets.isNotEmpty()) Box {
                        TextButton(enabled = canConfigure, onClick = { savedMenu = true }) { Text("Load saved") }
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
                PresetStage("TRANSCRIPTION PASSES")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(selected = !editingSecond, onClick = { second = false }, label = { Text("Pass 1") })
                    FilterChip(selected = editingSecond, onClick = {
                        if (state.secondPreset == null) onSecondPreset(if (state.preset == StudioPreset.KotobaQ5) StudioPreset.TurboQ8 else StudioPreset.KotobaQ5)
                        second = true
                    }, enabled = canConfigure || state.secondPreset != null,
                        label = { Text(if (state.secondPreset == null) "Add pass 2" else "Pass 2") })
                }
                if (state.secondPreset != null) {
                    Box {
                        TextButton(enabled = canConfigure, onClick = { mergeMenu = true }) { Text("Merge: " + state.mergeStrategy.displayName()) }
                        DropdownMenu(expanded = mergeMenu, onDismissRequest = { mergeMenu = false }) {
                            EnsembleMerge.Strategy.entries.forEach { strategy ->
                                DropdownMenuItem(text = { Text(strategy.displayName()) }, onClick = {
                                    onMergeStrategy(strategy)
                                    mergeMenu = false
                                })
                            }
                        }
                    }
                    TextButton(enabled = canConfigure, onClick = { second = false; onSecondPreset(null) }) { Text("Remove pass 2") }
                    Text("Passes run one after the other using Android models only. This is not the default desktop pairing.",
                        style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                PresetStage(if (editingSecond) "PASS 2 / CHRONOSJAV" else "PASS 1 / CHRONOSJAV")
                Text("Native Android preview · FireRedVAD or WhisperSeg", style = MaterialTheme.typography.titleSmall)
                Text("Both engines produce one Japanese subtitle per detected speech group. Choose how to time those cues below.",
                    style = MaterialTheme.typography.bodySmall)
                StudioPreset.entries.filter { it.recipe.isChronos }.forEach { preset ->
                    PresetOption(selectedPreset == preset, { choosePreset(preset) }, enabled = canConfigure) {
                        PresetStage("${preset.format}  /  ${preset.sizeMb} MB")
                        if (preset.usesWhisperSeg) Text("WhisperSeg detector · 119 MB shared by both recognizers",
                            style = MaterialTheme.typography.labelSmall)
                        Text(preset.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(preset.summary(), style = MaterialTheme.typography.bodySmall)
                    }
                }
                if (selectedPreset?.recipe?.isChronos == true) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Filter standalone noise tokens", style = MaterialTheme.typography.titleSmall)
                            Text("Turn off to keep responses like はい and うん. Raw Japanese export is unchanged.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = state.chronosDropNonverbal, enabled = canConfigure, onCheckedChange = onChronosDropNonverbal)
                    }
                    if (selectedPreset?.usesWhisperSeg == true) {
                        PresetStage("SCENE DETECTION / WHISPERSEG PASSES")
                        PresetOption(!state.semanticScenes && !state.auditokScenes, { onSemanticScenes(false) }, enabled = canConfigure) {
                            Text("Fixed analysis windows", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("Current default. No scene clustering.", style = MaterialTheme.typography.bodySmall)
                        }
                        PresetOption(state.semanticScenes && !state.auditokScenes, { onSemanticScenes(true) }, enabled = canConfigure) {
                            Text("Semantic scenes · Preview", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("WhisperJAV scene clustering with padded audio and source timing. Applies to WhisperSeg passes only. Very long recordings may need fixed windows.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                        PresetOption(state.auditokScenes, onAuditokScenes, enabled = canConfigure) {
                            Text("Auditok silence scenes · Preview", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text("Find chapters by silence, then split longer chapters in a second pass. No extra model. Applies to WhisperSeg passes only.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    PresetStage("SUBTITLE TIMING / BOTH CHRONOSJAV PASSES")
                    PresetOption(!state.chronosAlign && !state.chronosWhisperTiming, { onChronosAlignment(false) }, enabled = canConfigure) {
                        Text("VAD-only", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Faster. Use the detected speech-group boundaries.", style = MaterialTheme.typography.bodySmall)
                    }
                    PresetOption(state.chronosAlign && !state.chronosWhisperTiming, { onChronosAlignment(true) }, enabled = canConfigure) {
                        Text("Japanese forced alignment · 232 MB", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Run wav2vec2-ja after transcription to refine cue starts. Unusable timings fall back to the speech group. Raw Japanese export is unchanged.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    PresetOption(state.chronosWhisperTiming && !state.chronosAlign, onChronosWhisperTiming, enabled = canConfigure) {
                        Text("Whisper timing model · 488 MB", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Run Whisper Small after recognition to refine cue starts. It cannot replace or split subtitle text. Raw Japanese export is unchanged.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                    PresetOption(state.chronosAlign && state.chronosWhisperTiming, onChronosCombinedTiming, enabled = canConfigure) {
                        Text("Alignment + cue splitting · Preview", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                        Text("Uses both timing models (720 MB total). Split at supported Japanese breaks only when both models agree. Raw Japanese is unchanged.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 4.dp))
                PresetStage(if (editingSecond) "PASS 2 / SPEECH DETECTION" else "PASS 1 / SPEECH DETECTION")
                if (selectedPreset == StudioPreset.TinyAsrJapanese) {
                    Text("TinyASR uses its own Silero VAD and model-defined detection settings.",
                        style = MaterialTheme.typography.bodySmall)
                } else {
                    NativeSensitivity.entries.forEach { profile ->
                        val detail = when (profile) {
                            NativeSensitivity.Conservative -> "Stricter detection for clear recording. May miss quiet lines."
                            NativeSensitivity.Balanced -> "Starting point for regular dialogue and mixed sound."
                            NativeSensitivity.Aggressive -> "Includes more quiet speech, but may pick up background sounds."
                        }
                        PresetOption(selectedSensitivity == profile,
                            { if (editingSecond) onSecondSensitivity(profile) else onSensitivity(profile) }, enabled = canConfigure) {
                            Text(profile.name, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                            Text(detail, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                PresetStage(if (editingSecond) "PASS 2 / INDEPENDENT JAPANESE ENGINE" else "PASS 1 / INDEPENDENT JAPANESE ENGINE")
                val tiny = StudioPreset.TinyAsrJapanese
                PresetOption(selectedPreset == tiny, { choosePreset(tiny) }, enabled = canConfigure) {
                    PresetStage("INT4 ZIPFORMER / 41 MB INCLUDING SILERO VAD")
                    Text(tiny.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("TelegramMessenger/TinyASR", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    Text(tiny.summary(), style = MaterialTheme.typography.bodySmall)
                    Text("Verified compressed downloads. Temporary unpacking needs about 46 MB extra local storage.",
                        style = MaterialTheme.typography.labelSmall)
                }
                HorizontalDivider(Modifier.padding(vertical = 6.dp))
                PresetStage(if (editingSecond) "PASS 2 / ANDROID MODEL" else "PASS 1 / ANDROID MODEL")
                StudioPreset.entries.filterNot { it.recipe.isChronos || it == StudioPreset.TinyAsrJapanese }.forEach { preset ->
                    val source = preset.model.url.substringAfter("huggingface.co/", "").substringBefore("/resolve/")
                    PresetOption(selectedPreset == preset,
                        { if (editingSecond) onSecondPreset(preset) else onPreset(preset) }, enabled = canConfigure) {
                        PresetStage("${preset.format.substringBefore(" · ")}  /  ${preset.sizeMb} MB")
                        Text(preset.label, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        if (source.isNotEmpty()) Text(source, style = MaterialTheme.typography.labelSmall,
                            fontFamily = FontFamily.Monospace)
                        Text(preset.summary(), style = MaterialTheme.typography.bodySmall)
                    }
                }
                var tips by remember { mutableStateOf(false) }
                TextButton(onClick = { tips = !tips }) { Text(if (tips) "Hide pipeline details" else "Show pipeline details") }
                if (tips) {
                    PresetStage("AUDIO / 16 KHZ MONO")
                    Text("This app extracts the selected track once and reuses the cached audio for both passes. Model inference runs offline after the first download.",
                        style = MaterialTheme.typography.bodySmall)
                    PresetStage("DETECTION / " + (selectedPreset?.detectorLabel ?: "FireRedVAD").uppercase())
                    Text(when {
                        selectedPreset == StudioPreset.TinyAsrJapanese ->
                            "The independent TinyASR model uses its own Silero VAD; Whisper detector sensitivity does not apply."
                        selectedPreset?.usesWhisperSeg == true ->
                            "WhisperSeg detects quiet Japanese speech. Sensitivity changes the detector rules for the selected recognizer."
                        else -> "FireRed detects speech before transcription. Conservative / Balanced / Aggressive thresholds: 0.50 / 0.40 / 0.30."
                    }, style = MaterialTheme.typography.bodySmall)
                    PresetStage("TIMING / " + when {
                        selectedPreset == StudioPreset.TinyAsrJapanese -> "TINYASR MODEL TIMESTAMPS"
                        selectedPreset == StudioPreset.AnimeQ5 || selectedPreset?.recipe?.isChronos == true -> "SPEECH GROUPS"
                        else -> "MODEL TIMESTAMPS"
                    })
                    Text(if (selectedPreset == StudioPreset.TinyAsrJapanese)
                        "TinyASR supplies its own timed Japanese text for subtitle cues. This is not Whisper or ChronosJAV alignment."
                        else "Whisper-family models use native timestamps to form subtitle lines. Anime-Whisper uses one cue per detected speech group.",
                        style = MaterialTheme.typography.bodySmall)
                    Text("Model sizes describe downloads, not peak RAM. Both passes run locally and sequentially.",
                        style = MaterialTheme.typography.bodySmall)
                }
                HorizontalDivider(Modifier.padding(vertical = 5.dp))
                PresetStage("DESKTOP FEATURES / NOT AVAILABLE ON ANDROID")
                Text("ChronosJAV TEN, semantic scene detection and Whisper timestamp-model timing; classic Balanced/Fidelity/Fast/Faster, Transformers, and other GGUF engines.",
                    style = MaterialTheme.typography.bodySmall)
                Text("These Android recipes use fixed analysis windows instead of the original desktop semantic scenes.",
                    style = MaterialTheme.typography.bodySmall)
            }
        }
    }
}


@Composable
private fun PresetStage(text: String) {
    Text(text, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary)
}

@Composable
private fun PresetOption(selected: Boolean, onClick: () -> Unit, enabled: Boolean = true, content: @Composable ColumnScope.() -> Unit) {
    val colors = MaterialTheme.colorScheme
    OutlinedCard(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.outlinedCardColors(containerColor = if (selected) colors.primaryContainer else colors.surface),
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outlineVariant),
    ) {
        Row(Modifier.fillMaxWidth().padding(12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp), content = content)
            RadioButton(selected = selected, onClick = null)
        }
    }
}

private fun StudioPreset.summary(): String = when (this) {
    StudioPreset.TurboQ8 -> "Compact Turbo option for everyday Japanese subtitles."
    StudioPreset.TurboF16 -> "Unquantized Turbo weights; larger download."
    StudioPreset.LargeV2Q8 -> "Quantized Large v2 for comparing results without the full download size."
    StudioPreset.LargeV2F16 -> "Full-size Large v2; this is the desktop Whisper Large model default."
    StudioPreset.LargeV3Q5 -> "Smaller Large v3 weights for trying an alternative to Turbo or v2."
    StudioPreset.LargeV3F16 -> "Full-size Large v3; one of the largest downloads."
    StudioPreset.KotobaQ5 -> "Compact Japanese-focused option for dialogue."
    StudioPreset.KotobaF16 -> "Unquantized Japanese-focused weights; this is the desktop Kotoba model default."
    StudioPreset.AnimeQ5 -> "Original lightweight Android Anime-Whisper path; distinct from ChronosJAV."
    StudioPreset.ChronosAnimeQ5 -> "Text-only Anime-Whisper with ChronosJAV grouping and Anime-specific cleanup. Reuses an installed Anime Q5 weight."
    StudioPreset.ChronosAnimeWhisperSeg -> "Same Anime Q5 weights, with the original WhisperSeg detector. Semantic scenes are not yet available."
    StudioPreset.ChronosQwenWhisperSeg -> "Same Qwen3-ASR weights, with the original WhisperSeg detector. Semantic scenes are not yet available."
    StudioPreset.ChronosQwenQ4 -> "Qwen3-ASR text recognition with ChronosJAV speech grouping. Larger download and more CPU/RAM than Anime Q5."
    StudioPreset.TinyAsrJapanese -> "Compact Japanese-only recognition with its own native timed text and Silero VAD. Separate from Whisper and ChronosJAV."
}

private fun StudioPreset.pipelineLabel(sensitivity: NativeSensitivity): String =
    label + " · " + if (this == StudioPreset.TinyAsrJapanese) detectorLabel else sensitivity.name

private fun EnsembleMerge.Strategy.displayName(): String = when (this) {
    EnsembleMerge.Strategy.FULL -> "Full merge"
    EnsembleMerge.Strategy.PASS1_PRIMARY -> "Pass 1 primary"
    EnsembleMerge.Strategy.PASS2_PRIMARY -> "Pass 2 primary"
    EnsembleMerge.Strategy.PASS1_OVERLAP -> "Pass 1 on overlap"
    EnsembleMerge.Strategy.PASS2_OVERLAP -> "Pass 2 on overlap"
    EnsembleMerge.Strategy.SMART -> "Smart merge"
    EnsembleMerge.Strategy.LONGEST -> "Prefer longer text"
}
