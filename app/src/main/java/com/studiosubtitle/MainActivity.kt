package com.studiosubtitle

import android.app.Activity
import android.app.ActivityManager
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.os.PowerManager
import android.os.Process
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { StudioApp() }
    }
}

private val Palette = darkColorScheme(
    primary = Color(0xFFA8C7FA), onPrimary = Color(0xFF062E6F), primaryContainer = Color(0xFF193867),
    background = Color(0xFF0D0F12), surface = Color(0xFF171A21), surfaceVariant = Color(0xFF262C3A),
    onBackground = Color(0xFFE5E9F2), onSurface = Color(0xFFE5E9F2), error = Color(0xFFFDA3A3)
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioApp(vm: StudioViewModel = viewModel()) {
    val s by vm.state.collectAsState()
    var nextMode by rememberSaveable { mutableStateOf(StudioMode.VIDEO.name) }
    var overlay by rememberSaveable { mutableStateOf(false) }
    var clear by rememberSaveable { mutableStateOf(false) }
    var rerun by rememberSaveable { mutableStateOf(false) }
    var presets by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.select(uri, StudioMode.valueOf(nextMode))
    }
    val saveAudio = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri != null) vm.export(uri, true)
    }
    val saveSrt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        if (uri != null) vm.export(uri, false)
    }
    val saveFormatted = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        vm.saveEditorExport(if (result.resultCode == Activity.RESULT_OK) result.data?.data else null)
    }
    val project = s.active
    BackHandler(project != null && !s.running) { vm.home() }
    MaterialTheme(colorScheme = Palette) {
        Scaffold(
            topBar = { TopAppBar(title = {
                Column { Text("Studio Subtitle", fontWeight = FontWeight.Bold)
                    Text(if (project == null) "Android • Offline Japanese subtitles" else project.title,
                        style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
            }, navigationIcon = {
                if (project != null) TextButton(onClick = vm::home, enabled = !s.running && !s.downloading) { Text("Back") }
            }, actions = {
                TextButton(onClick = { overlay = !overlay }) { Text(if (overlay) "Hide stats" else "Stats") }
            }) }
        ) { pad ->
            Column(Modifier.fillMaxSize().padding(pad).padding(horizontal = 14.dp)) {
                if (overlay) PerformanceOverlay()
                if (s.running) ProgressStrip(s.stage, s.progress, vm::cancel)
                if (s.downloading) {
                    Text(s.stage.ifBlank { "Downloading models" }, modifier = Modifier.padding(vertical = 4.dp))
                    if (s.progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                    else LinearProgressIndicator(progress = { s.progress ?: 0f }, modifier = Modifier.fillMaxWidth())
                    Text("You can leave the app while Android downloads the model.", style = MaterialTheme.typography.bodySmall)
                }
                s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, modifier = Modifier.padding(vertical = 6.dp)) }
                s.info?.let { Text(it, color = MaterialTheme.colorScheme.primary, modifier = Modifier.padding(vertical = 6.dp)) }
                if (project == null) {
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("New project", style = MaterialTheme.typography.titleLarge)
                        StudioMode.entries.forEach { m ->
                            OutlinedButton(onClick = {
                                nextMode = m.name
                                picker.launch(if (m.video) arrayOf("video/*") else arrayOf("audio/*"))
                            }, enabled = !s.running && !s.downloading, modifier = Modifier.fillMaxWidth()) { Text(m.title) }
                        }
                        ModelCard(s, vm::modelSetup, onPresets = { presets = true })
                        Text("Recent projects", style = MaterialTheme.typography.titleLarge)
                        if (s.projects.isEmpty()) Text("Imported projects and recovered jobs will appear here.")
                        s.projects.forEach { entry ->
                            OutlinedCard(onClick = { vm.open(entry) }, enabled = !s.running && !s.downloading,
                                modifier = Modifier.fillMaxWidth()) {
                                Column(Modifier.padding(12.dp)) {
                                    Text(entry.title, fontWeight = FontWeight.SemiBold)
                                    Text(entry.mode.title, style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                        if (s.storageAudioCount > 0) {
                            TextButton(onClick = { clear = true }, enabled = !s.running && !s.downloading) {
                                Text("Clear cached audio (" + s.storageAudioCount + ")")
                            }
                        }
                        Spacer(Modifier.height(14.dp))
                    }
                } else {
                    val shortName = project.title.substringBeforeLast('.', project.title).ifBlank { "studio-subtitle" }
                    if (project.mode != StudioMode.EXTRACT) {
                        TextButton(onClick = { presets = true }, enabled = !s.running && !s.downloading) {
                            Text(s.preset.label + " · " + s.preset.format + " · " + s.sensitivity.name)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                        val needsModel = project.mode != StudioMode.EXTRACT && !s.modelsReady
                        if (needsModel) {
                            Button(onClick = vm::modelSetup, enabled = !s.running && !s.downloading) { Text("Get models") }
                        } else {
                            Button(onClick = { if (s.savedCues) rerun = true else vm.start() }, enabled = !s.running && !s.downloading) {
                                Text(when {
                                    project.mode == StudioMode.EXTRACT -> if (s.hasAudio) "Check audio" else "Extract"
                                    s.savedCues -> "Run again"
                                    s.hasAudio -> "Use saved audio"
                                    else -> "Transcribe"
                                })
                            }
                        }
                        if (s.hasAudio) {
                            OutlinedButton(onClick = { saveAudio.launch(shortName + ".wav") }, enabled = !s.running && !s.downloading) { Text("Save audio") }
                        }
                    }
                    if (project.mode != StudioMode.EXTRACT && s.savedCues && !s.running) {
                        key(project.id) {
                            StudioEditor(source = Uri.parse(project.uri), isVideo = project.mode.video,
                                wav = if (s.hasAudio) vm.audioPath(project) else null, cues = s.cues,
                                onCuesChanged = vm::updateCues, projectKey = project.id,
                                onExportFormat = { output ->
                                    vm.prepareEditorExport(output)
                                    saveFormatted.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                                        addCategory(Intent.CATEGORY_OPENABLE)
                                        type = output.mime
                                        putExtra(Intent.EXTRA_TITLE, shortName + ".ja." + output.extension)
                                    })
                                }, onExport = { saveSrt.launch(shortName + ".ja.srt") })
                        }
                    } else if (!s.running) {
                        Spacer(Modifier.height(10.dp))
                        Text(if (s.hasAudio) "Extracted audio is saved for recovery." else
                            "Track " + (project.track + 1) + " • the app saves a recovery copy after extraction.")
                        if (project.mode != StudioMode.EXTRACT && !s.modelsReady) {
                            Text("Downloads the selected speech models and FireRed once. Transcription runs offline after setup.",
                                style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            }
        }
        s.pick?.let { pick ->
            AlertDialog(onDismissRequest = vm::dismissPick, title = { Text("Choose an audio track") },
                text = {
                    Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                        Text(pick.title)
                        pick.tracks.forEach { track ->
                            TextButton(onClick = { vm.pickTrack(track.index) }, enabled = !s.running && !s.downloading) { Text(track.label) }
                        }
                    }
                }, confirmButton = {}, dismissButton = { TextButton(onClick = vm::dismissPick) { Text("Cancel") } })
        }
        if (presets) StudioPresetPicker(s, vm::setPreset, vm::setSensitivity, vm::setSecondPreset,
            vm::setSecondSensitivity, vm::setMergeStrategy, vm::saveNamedPreset, vm::loadNamedPreset) { presets = false }
        if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("Clear recovery audio?") },
            text = { Text("Your subtitle edits and exported audio will stay. Unfinished projects may need to extract again.") },
            confirmButton = { TextButton(onClick = { clear = false; vm.clearAudio() }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { clear = false }) { Text("Keep") } })
        if (rerun) AlertDialog(onDismissRequest = { rerun = false }, title = { Text("Transcribe again?") },
            text = { Text("A successful run replaces current subtitles, including manual edits. Export the current SRT first if you want a copy.") },
            confirmButton = { TextButton(onClick = { rerun = false; vm.start() }) { Text("Run again") } },
            dismissButton = { TextButton(onClick = { rerun = false }) { Text("Cancel") } })
    }
}

@Composable
private fun ModelCard(s: StudioState, download: () -> Unit, onPresets: () -> Unit) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(13.dp)) {
            Text("Transcription preset", style = MaterialTheme.typography.titleMedium)
            Text(s.preset.label + " · " + s.preset.format + " · " + s.sensitivity.name)
            if (s.secondPreset != null) Text("Pass 2: " + s.secondPreset.label + " · " + s.mergeStrategy.id)
            Text(if (s.modelsReady) "Models ready for offline use"
                else "One-time setup · " + listOfNotNull(s.preset, s.secondPreset).distinct()
                    .sumOf { it.sizeMb } + " MB for selected weights, plus FireRedVAD")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onPresets, enabled = !s.running && !s.downloading) { Text("Choose preset") }
                if (!s.modelsReady) TextButton(onClick = download, enabled = !s.running && !s.downloading) {
                    Text("Download models")
                }
            }
        }
    }
}

@Composable
private fun ProgressStrip(stage: String, progress: Float?, cancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stage.ifBlank { "Working" }, modifier = Modifier.weight(1f))
            TextButton(onClick = cancel) { Text("Cancel") }
        }
        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
    }
}

@Composable
private fun PerformanceOverlay() {
    val context = LocalContext.current.applicationContext
    var values by remember { mutableStateOf("Sampling app performance…") }
    LaunchedEffect(context) {
        val activity = context.getSystemService(ActivityManager::class.java)
        val power = context.getSystemService(PowerManager::class.java)
        var oldCpu = Process.getElapsedCpuTime()
        var oldTime = SystemClock.elapsedRealtime()
        var lastRam = 0
        var ticks = 0
        while (true) {
            delay(1_000)
            values = withContext(Dispatchers.Default) {
                val time = SystemClock.elapsedRealtime()
                val cpuTime = Process.getElapsedCpuTime()
                val cpu = (100.0 * (cpuTime - oldCpu) / (time - oldTime).coerceAtLeast(1))
                oldCpu = cpuTime
                oldTime = time
                if (ticks++ % 4 == 0) {
                    val mem = Debug.MemoryInfo()
                    Debug.getMemoryInfo(mem)
                    lastRam = mem.totalPss / 1024
                }
                val free = ActivityManager.MemoryInfo().also { activity.getMemoryInfo(it) }.availMem / (1024 * 1024)
                val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
                val pct = if (level >= 0 && scale > 0) (level * 100 / scale).toString() + "%" else "unavailable"
                val plugged = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
                val heat = if (Build.VERSION.SDK_INT >= 29) when (power.currentThermalStatus) {
                    PowerManager.THERMAL_STATUS_NONE -> "Normal"
                    PowerManager.THERMAL_STATUS_LIGHT -> "Light load"
                    PowerManager.THERMAL_STATUS_MODERATE -> "Moderate"
                    PowerManager.THERMAL_STATUS_SEVERE -> "Throttling"
                    PowerManager.THERMAL_STATUS_CRITICAL, PowerManager.THERMAL_STATUS_EMERGENCY,
                    PowerManager.THERMAL_STATUS_SHUTDOWN -> "Critical"
                    else -> "Unavailable"
                } else "Unavailable"
                String.format(Locale.ROOT, "App CPU %.0f%% (one core = 100%%)  •  App RAM %d MB\nPhone RAM free %d MB  •  Battery %s%s  •  Thermal %s",
                    cpu, lastRam, free, pct, if (plugged) " plugged in" else "", heat)
            }
        }
    }
    Card(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Text(values, Modifier.padding(10.dp), fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
    }
}
