package com.studiosubtitle

import android.app.Activity
import android.Manifest
import android.app.NotificationManager
import android.content.Intent
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import android.provider.Settings
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { StudioApp((application as StudioApplication).studio) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioApp(vm: StudioViewModel) {
    val s by vm.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var nextMode by rememberSaveable { mutableStateOf(StudioMode.VIDEO.name) }
    var overlay by rememberSaveable { mutableStateOf(false) }
    var appearance by remember { mutableStateOf(StudioAppearance.read(context)) }
    var themePicker by rememberSaveable { mutableStateOf(false) }
    var jobMonitor by rememberSaveable { mutableStateOf(true) }
    val tracking by StudioBackgroundService.tracking.collectAsState()
    var notificationAllowed by remember { mutableStateOf(studioNotificationsAllowed(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) notificationAllowed = studioNotificationsAllowed(context)
        }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer) }
    }
    val notificationPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        notificationAllowed = studioNotificationsAllowed(context)
        if (it) vm.trackRunningJob()
    }
    fun maybeAskForJobNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            val choices = context.getSharedPreferences("studio_notice_choice", Context.MODE_PRIVATE)
            if (!choices.getBoolean("asked", false)) {
                choices.edit().putBoolean("asked", true).apply()
                notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }
    fun runMediaJob() { vm.start(); maybeAskForJobNotifications() }
    fun startModelDownloads() { vm.modelSetup(); maybeAskForJobNotifications() }
    var clear by rememberSaveable { mutableStateOf(false) }
    var rerun by rememberSaveable { mutableStateOf(false) }
    var presets by rememberSaveable { mutableStateOf(false) }
    var projectTools by rememberSaveable { mutableStateOf(false) }
    var lastRun by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.select(uri, StudioMode.valueOf(nextMode))
    }
    val saveAudio = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri != null) vm.export(uri, true)
    }
    val saveRaw = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        if (uri != null) vm.exportRawJapanese(uri)
    }
    val saveSrt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        if (uri != null) vm.export(uri, false)
    }
    val saveFormatted = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        vm.saveEditorExport(if (result.resultCode == Activity.RESULT_OK) result.data?.data else null)
    }
    val project = s.active
    val liveJob = s.backgroundWork || s.downloading
    val editorVisible = project != null && project.mode != StudioMode.EXTRACT && s.savedCues && !liveJob
    val available = !s.running && !s.downloading
    val editorSnackbar = remember { SnackbarHostState() }
    LaunchedEffect(project?.id, editorVisible, s.error, s.info) {
        if (editorVisible) (s.error ?: s.info)?.let { editorSnackbar.showSnackbar(it) }
    }
    val shortName = project?.title?.let { it.substringBeforeLast('.', it) }
        ?.ifBlank { "studio-subtitle" } ?: "studio-subtitle"
    BackHandler(project != null && available) { vm.home() }
    StudioAppearanceTheme(appearance) {
        Scaffold(
            containerColor = StudioBase,
            topBar = {
                if (!editorVisible) {
                    StudioWorkspaceBar(project, available, if (liveJob) jobMonitor else overlay, vm::home,
                        jobTitle = if (liveJob) "Live job" else null, onTheme = if (liveJob) null else ({ themePicker = true })) { if (liveJob) jobMonitor = !jobMonitor else overlay = !overlay }
                }
            }
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                if (liveJob) {
                    StudioProgressScreen(stage = s.stage, progress = s.progress,
                        onCancel = if (s.backgroundWork) vm::cancel else null,
                        modifier = Modifier.fillMaxSize(),
                        notificationAvailable = notificationAllowed && tracking,
                        startedMs = s.jobStartedMs, download = s.downloading,
                        extractOnly = project?.mode == StudioMode.EXTRACT && !s.downloading) {
                        if (jobMonitor) StudioPerformanceMonitor()
                        if (!notificationAllowed) TextButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        }) { Text("Enable progress notifications") }
                        else if (!tracking) TextButton(onClick = vm::trackRunningJob) { Text("Track in notifications") }
                        StudioJobConsole(s.jobTrace)
                    }
                } else if (editorVisible) {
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
                            }, onExport = { saveSrt.launch(shortName + ".ja.srt") },
                            projectTitle = project.title,
                            onBack = if (available) vm::home else null,
                            onProjectTools = { projectTools = true },
                            onSaveRawJapanese = if (s.hasRawJapanese && available) {
                                { saveRaw.launch(shortName + ".raw.ja.srt") }
                            } else null,
                            onShareFormat = { output ->
                                scope.launch {
                                    try {
                                        val send = stageStudioSubtitleShare(context, shortName, output)
                                        context.startActivity(Intent.createChooser(send, "Share subtitles"))
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        editorSnackbar.showSnackbar("Could not share subtitles. Try Save file instead.")
                                    }
                                }
                            })
                    }
                    if (overlay) ModalBottomSheet(onDismissRequest = { overlay = false }) {
                        Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp).padding(bottom = 14.dp)) {
                            StudioPerformanceMonitor()
                        }
                    }
                    SnackbarHost(editorSnackbar, Modifier.align(Alignment.BottomCenter))
                } else {
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        if (overlay) StudioPerformanceMonitor()
                        StudioTaskFeedback(s, vm::cancel)
                        if (s.jobTrace.isNotEmpty()) TextButton(onClick = { lastRun = true }) { Text("Last job details") }
                        if (project == null) {
                            StudioWorkspaceHome(s, available,
                                onImport = { mode ->
                                    nextMode = mode.name
                                    picker.launch(if (mode.video) arrayOf("video/*") else arrayOf("audio/*"))
                                },
                                onPreset = { presets = true }, onDownload = ::startModelDownloads,
                                onProject = vm::open, onClear = { clear = true })
                        } else if (!s.running) {
                            val needsModel = project.mode != StudioMode.EXTRACT && !s.modelsReady
                            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(project.mode.title, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelMedium)
                                Text(project.title, style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(if (s.hasAudio) "Recovery audio available" else "Audio track " + (project.track + 1),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            }
                            if (project.mode != StudioMode.EXTRACT) {
                                ModelCard(s, ::startModelDownloads, onPresets = { presets = true })
                            }
                            if (!needsModel) {
                                Button(onClick = { if (s.savedCues) rerun = true else runMediaJob() },
                                    enabled = available, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                                    Text(when {
                                        project.mode == StudioMode.EXTRACT -> if (s.hasAudio) "Check audio" else "Extract audio"
                                        s.savedCues -> "Transcribe again"
                                        s.hasAudio -> "Transcribe saved audio"
                                        else -> "Transcribe"
                                    }, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (s.hasAudio) OutlinedButton(onClick = { saveAudio.launch(shortName + ".wav") },
                                enabled = available, modifier = Modifier.fillMaxWidth()) { Text("Save audio as WAV") }
                            Text("Studio Subtitle keeps finished extraction for recovery, so you can skip it next time.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        if (projectTools && project != null) ModalBottomSheet(onDismissRequest = { projectTools = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Project tools", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                TextButton(onClick = { projectTools = false; presets = true }, enabled = available) { Text("Transcription presets") }
                if (!s.modelsReady) TextButton(onClick = { projectTools = false; startModelDownloads() },
                    enabled = available) { Text("Download selected models") }
                if (s.hasAudio) TextButton(onClick = { projectTools = false; saveAudio.launch(shortName + ".wav") },
                    enabled = available) { Text("Save audio as WAV") }
                if (s.hasRawJapanese) TextButton(onClick = { projectTools = false; saveRaw.launch(shortName + ".raw.ja.srt") },
                    enabled = available) { Text("Save Raw Japanese SRT") }
                else if (s.savedCues) Text("Transcribe again to capture a raw Japanese version.",
                    style = MaterialTheme.typography.bodySmall)
                TextButton(onClick = { projectTools = false; rerun = true },
                    enabled = available && s.modelsReady) { Text("Transcribe again") }
                TextButton(onClick = { projectTools = false; themePicker = true }) { Text("App theme") }
                if (s.jobTrace.isNotEmpty()) TextButton(onClick = { projectTools = false; lastRun = true }) {
                    Text("Pipeline console")
                }
                TextButton(onClick = { overlay = !overlay; projectTools = false }) {
                    Text(if (overlay) "Hide performance overlay" else "Show performance overlay")
                }
            }
        }
        if (themePicker) ModalBottomSheet(onDismissRequest = { themePicker = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 20.dp)) {
                StudioThemePicker(appearance) { next -> appearance = next; next.save(context) }
            }
        }
        if (lastRun) ModalBottomSheet(onDismissRequest = { lastRun = false }) {
            Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(14.dp)) {
                StudioJobConsole(s.jobTrace, all = true)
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
            confirmButton = { TextButton(onClick = { rerun = false; runMediaJob() }) { Text("Run again") } },
            dismissButton = { TextButton(onClick = { rerun = false }) { Text("Cancel") } })
    }
}

@Composable
private fun StudioWorkspaceBar(
    project: StudioProject?, available: Boolean, overlay: Boolean, back: () -> Unit,
    jobTitle: String? = null, onTheme: (() -> Unit)? = null, stats: () -> Unit
) {
    Surface(color = StudioBase, tonalElevation = 0.dp) {
        Column(Modifier.fillMaxWidth().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().heightIn(min = 54.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (project != null) TextButton(onClick = back, enabled = available) { Text("Back") }
                else Surface(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(10.dp)) {
                    Text("CC", Modifier.padding(horizontal = 9.dp, vertical = 6.dp),
                        color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.ExtraBold,
                        fontFamily = FontFamily.Monospace, fontSize = 15.sp)
                }
                Text(jobTitle ?: if (project == null) "Studio Subtitle" else "Project setup", Modifier.weight(1f),
                    style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.ExtraBold,
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (onTheme != null) TextButton(onClick = onTheme) { Text("Theme") }
                TextButton(onClick = stats) { Text(if (overlay) "Hide stats" else "Stats") }
            }
            HorizontalDivider(color = StudioStroke)
        }
    }
}

@Composable
private fun StudioWorkspaceHome(
    s: StudioState, available: Boolean, onImport: (StudioMode) -> Unit, onPreset: () -> Unit,
    onDownload: () -> Unit, onProject: (StudioProject) -> Unit, onClear: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 4.dp, bottom = 16.dp)) {
        Surface(shape = RoundedCornerShape(20.dp), border = BorderStroke(1.dp, StudioStroke), color = Color.Transparent) {
            Column(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(StudioRaised, StudioPanel, StudioBase)))
                .padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("OFFLINE WORKSPACE", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelSmall,
                    letterSpacing = 1.5.sp, fontWeight = FontWeight.Bold)
                Text("New project", style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.ExtraBold)
                Text("Turn Japanese video or audio into editable subtitles.",
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { onImport(StudioMode.VIDEO) }, enabled = available,
                    modifier = Modifier.fillMaxWidth().padding(top = 3.dp).heightIn(min = 50.dp)) {
                    Text("Import video", fontWeight = FontWeight.Bold)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { onImport(StudioMode.AUDIO) }, enabled = available, modifier = Modifier.weight(1f)) {
                        Text("Import audio")
                    }
                    OutlinedButton(onClick = { onImport(StudioMode.EXTRACT) }, enabled = available, modifier = Modifier.weight(1f)) {
                        Text("Extract audio")
                    }
                }
            }
        }
        ModelCard(s, onDownload, onPreset)
        Text("Recent projects", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
        if (s.projects.isEmpty()) {
            Surface(shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, StudioStroke)) {
                Text("Your imported projects will appear here.", Modifier.fillMaxWidth().padding(16.dp),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        s.projects.forEach { entry ->
            OutlinedCard(onClick = { onProject(entry) }, enabled = available, modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp), border = BorderStroke(1.dp, StudioStroke)) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (entry.mode == StudioMode.VIDEO) "CC" else "WAV", color = MaterialTheme.colorScheme.secondary,
                        fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.labelMedium)
                    Column(Modifier.weight(1f)) {
                        Text(entry.title, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(entry.mode.title, style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Text("›", color = MaterialTheme.colorScheme.primary)
                }
            }
        }
        if (s.storageAudioCount > 0) TextButton(onClick = onClear, enabled = available) {
            Text("Clear cached audio (" + s.storageAudioCount + ")")
        }
    }
}

@Composable
private fun StudioTaskFeedback(s: StudioState, cancel: () -> Unit) {
    if (!(s.running || s.downloading || s.error != null || s.info != null)) return
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, StudioStroke)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (s.running) ProgressStrip(s.stage, s.progress, cancel)
            if (s.downloading) {
                Text(s.stage.ifBlank { "Downloading models" }, style = MaterialTheme.typography.labelLarge)
                if (s.progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else LinearProgressIndicator(progress = { s.progress ?: 0f }, modifier = Modifier.fillMaxWidth())
                Text("Downloads continue when you leave the app.", style = MaterialTheme.typography.bodySmall)
            }
            s.error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
            s.info?.let { Text(it, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall) }
        }
    }
}

@Composable
private fun ModelCard(s: StudioState, download: () -> Unit, onPresets: () -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(16.dp), border = BorderStroke(1.dp, StudioStroke)) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text("Transcription preset", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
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

private fun studioNotificationsAllowed(context: Context): Boolean {
    val settings = context.getSystemService(NotificationManager::class.java)
    return settings.areNotificationsEnabled() &&
        settings.getNotificationChannel(StudioBackgroundService.CHANNEL)?.importance != NotificationManager.IMPORTANCE_NONE &&
        (Build.VERSION.SDK_INT < 33 || context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED)
}
