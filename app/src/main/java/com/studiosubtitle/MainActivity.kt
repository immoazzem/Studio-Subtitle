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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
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
import androidx.lifecycle.repeatOnLifecycle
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

private enum class StudioSection(val label: String, val glyph: EditorIcon) {
    STUDIO("Studio", EditorIcon.FRAME), PIPELINE("Pipeline", EditorIcon.STYLE),
    QUEUE("Queue", EditorIcon.SCRIPT), EXPORT("Export", EditorIcon.EXPORT)
}

@Composable
private fun StudioNavigation(section: StudioSection, onChange: (StudioSection) -> Unit) {
    NavigationBar(containerColor = StudioPanel, windowInsets = NavigationBarDefaults.windowInsets) {
        StudioSection.entries.forEach { entry ->
            NavigationBarItem(selected = section == entry, onClick = { onChange(entry) },
                icon = { EditorGlyph(entry.glyph, if (section == entry) StudioBlue else StudioMuted, Modifier.size(21.dp)) },
                label = { Text(entry.label, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall) },
                colors = NavigationBarItemDefaults.colors(indicatorColor = StudioRaised, selectedTextColor = StudioBlue,
                    unselectedTextColor = StudioMuted))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StudioApp(vm: StudioViewModel) {
    val s by vm.state.collectAsState()
    val owned = vm.ownedPipeline
    val batch by vm.batchEntries.collectAsState()
    val backupAssets by vm.modelAssets.collectAsState()
    var section by rememberSaveable { mutableStateOf(StudioSection.STUDIO) }
    var batchMode by rememberSaveable { mutableStateOf(StudioQueueMode.VIDEO) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    fun copyDebugLog() = copyStudioDebugLog(context, vm.debugLogToCopy())
    var nextMode by rememberSaveable { mutableStateOf(StudioMode.VIDEO.name) }
    var overlay by rememberSaveable { mutableStateOf(false) }
    var appearance by remember { mutableStateOf(StudioAppearance.read(context)) }
    var themePicker by rememberSaveable { mutableStateOf(false) }
    var jobMonitor by rememberSaveable { mutableStateOf(true) }
    val tracking by StudioBackgroundService.tracking.collectAsState()
    var notificationAllowed by remember { mutableStateOf(studioNotificationsAllowed(context)) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(lifecycle, vm) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) { vm.recoverModelTrackerWhileResumed() }
    }
    DisposableEffect(lifecycle, context) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                notificationAllowed = studioNotificationsAllowed(context)
                vm.refreshExtractedWav()
            }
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
    var confirmSpeechRepair by rememberSaveable { mutableStateOf(false) }
    fun startModelDownloads() {
        if (owned != null) { vm.modelSetup(); return }
        if (s.damagedSpeechModels.isNotEmpty()) confirmSpeechRepair=true
        else { vm.modelSetup(); maybeAskForJobNotifications() }
    }
    val speechDownloadAction = if (s.damagedSpeechModels.isEmpty()) "Download selected models" else "Repair selected models"
    var clear by rememberSaveable { mutableStateOf(false) }
    var rerun by rememberSaveable { mutableStateOf(false) }
    var projectTools by rememberSaveable { mutableStateOf(false) }
    var confirmTranslatorDownload by rememberSaveable { mutableStateOf(false) }
    var translationOptions by rememberSaveable { mutableStateOf(false) }
    var englishPreview by rememberSaveable { mutableStateOf(false) }
    var modelBackups by rememberSaveable { mutableStateOf(false) }
    var modelBackupKeys by rememberSaveable { mutableStateOf(arrayListOf<String>()) }
    var translationContext by rememberSaveable { mutableIntStateOf(2) }
    var jobDetails by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.select(uri, StudioMode.valueOf(nextMode))
    }
    val multiPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { files ->
        vm.addBatchFiles(batchMode, files)
    }
    var backupProjectId by rememberSaveable { mutableStateOf<String?>(null) }
    val projectBackupFolder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val id = backupProjectId
        backupProjectId = null
        if (id != null && uri != null) vm.backupSubtitleProject(id, uri)
    }
    val projectRestoreFile = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.restoreSubtitleProject(uri)
    }
    val saveAudio = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        if (uri != null) vm.export(uri, true)
    }
    val saveRaw = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        if (uri != null) vm.exportRawJapanese(uri)
    }
    var englishExportProject by rememberSaveable { mutableStateOf<String?>(null) }
    var englishExportRevision by rememberSaveable { mutableStateOf<String?>(null) }
    var englishExportOrigin by rememberSaveable { mutableStateOf(StudioEnglishExport.SAVED) }
    val saveEnglish = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        val id = englishExportProject; val revision = englishExportRevision; val origin = englishExportOrigin
        englishExportProject = null; englishExportRevision = null; englishExportOrigin = StudioEnglishExport.SAVED
        if (uri != null) vm.exportEnglish(uri, id, revision, origin)
    }
    val backupFolderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        val keys = modelBackupKeys.toList()
        modelBackupKeys = arrayListOf()
        if (uri != null && keys.isNotEmpty()) {
            modelBackups = false
            vm.saveModelBackups(keys, uri)
            maybeAskForJobNotifications()
        }
    }
    val restoreModelPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        if (uris.isNotEmpty()) {
            modelBackups = false
            vm.restoreModelsFromBackup(uris)
            maybeAskForJobNotifications()
        }
    }
    val saveSrt = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/x-subrip")) { uri ->
        if (uri != null) vm.export(uri, false)
    }
    val saveFormatted = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        vm.saveEditorExport(if (result.resultCode == Activity.RESULT_OK) result.data?.data else null)
    }
    val project = s.active
    var deleteWav by rememberSaveable(project?.id) { mutableStateOf(false) }
    val audioExportName = studioAudioExportName(project?.title)
    val sharedVideoWav = project?.mode?.video == true && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
    val wavAction = when {
        sharedVideoWav && s.savedExtractedWav != null -> "Delete saved WAV"
        sharedVideoWav && s.hasAudio -> "Save WAV"
        sharedVideoWav && project?.mode == StudioMode.VIDEO -> "Extract and save WAV"
        s.hasAudio -> if (project?.mode == StudioMode.EXTRACT) "Save WAV" else "Save audio as WAV"
        else -> null
    }
    fun manageProjectWav() {
        val p = project ?: return
        when {
            sharedVideoWav && s.savedExtractedWav != null -> deleteWav = true
            sharedVideoWav -> vm.saveExtractedWav(p.id)
            s.hasAudio -> saveAudio.launch(audioExportName)
        }
    }
    val liveJob = s.backgroundWork || s.downloading
    // A model download doesn't touch saved cues. A media job can replace
    // them, so leave Studio on the project screen until the job finishes.
    val editorVisible = project != null && project.mode != StudioMode.EXTRACT && !project.mode.subtitleOnly && s.savedCues && !s.running
    val subtitleOnlyVisible = project?.mode?.subtitleOnly == true
    val studioEditorVisible = editorVisible && section == StudioSection.STUDIO
    val available = !s.running && !s.downloading && !s.savingSubtitleCue
    val editorSnackbar = remember { SnackbarHostState() }
    LaunchedEffect(project?.id, studioEditorVisible, section, s.error, s.info, s.englishIssue) {
        if (studioEditorVisible || subtitleOnlyVisible || section == StudioSection.EXPORT || section == StudioSection.PIPELINE) {
            // The English panel already explains this hold. Don't cover its Retry/copy buttons
            // with the same snackbar, especially during repeated reads on a small screen.
            val visible = s.error ?: s.info
            if (visible != null && visible != s.englishIssue?.notice && visible != "Saved English is available again.") {
                // On Export the error has its own measured space. Keep it readable while the
                // user scrolls or opens Files; the next state change replaces the message.
                val duration = if (section == StudioSection.EXPORT && s.error != null)
                    SnackbarDuration.Indefinite else SnackbarDuration.Short
                editorSnackbar.showSnackbar(message = visible, duration = duration)
            }
        }
    }
    val shortName = project?.title?.let { it.substringBeforeLast('.', it) }
        ?.ifBlank { "studio-subtitle" } ?: "studio-subtitle"
    fun chooseEnglishExport(origin: StudioEnglishExport = StudioEnglishExport.SAVED) {
        val id = project?.id ?: return
        val revision = when (origin) {
            StudioEnglishExport.SAVED -> s.englishFileRevision
            StudioEnglishExport.READABLE_COPY -> s.englishRecoveryRevision
            StudioEnglishExport.LAST_OPENED_COPY -> s.englishLastOpened?.revision
        } ?: return
        if ((origin == StudioEnglishExport.SAVED) != (s.englishIssue == null)) return
        englishExportProject = id; englishExportRevision = revision; englishExportOrigin = origin
        val suffix = when (origin) {
            StudioEnglishExport.SAVED -> if (s.englishStale) ".previous.en.srt" else ".en.srt"
            StudioEnglishExport.READABLE_COPY -> ".recovered.en.srt"
            StudioEnglishExport.LAST_OPENED_COPY -> ".last-opened.en.srt"
        }
        saveEnglish.launch(shortName + suffix)
    }
    fun startTranslation() {
        if (!available || s.englishIssue != null) return
        if (s.translationModelReady || s.translationModelCanCheck) {
            vm.translateEnglish(translationContext)
            maybeAskForJobNotifications()
        } else confirmTranslatorDownload = true
    }

    val translationActions: @Composable () -> Unit = {
        StudioTranslationActions(s.cues.any { it.text.isNotBlank() && it.endMs > it.startMs },
            s.englishTrack, s.englishStale, available, s.englishIssue, vm::retryReadingEnglish,
            onSaveReadable = s.englishRecoveryRevision?.let { { chooseEnglishExport(StudioEnglishExport.READABLE_COPY) } },
            onSaveLastOpened = s.englishLastOpened?.takeIf { it.revision != s.englishRecoveryRevision }
                ?.let { { chooseEnglishExport(StudioEnglishExport.LAST_OPENED_COPY) } },
            onSaveJapanese = { saveSrt.launch(shortName + ".ja.srt") },
            onTranslate = ::startTranslation,
            onSaveEnglish = { chooseEnglishExport() },
            onPreviewEnglish = { englishPreview = true }, onOptions = { translationOptions = true })
    }
    fun saveFormattedFile(output: StudioEditorExport, filename: String = shortName + ".ja." + output.extension) {
        vm.prepareEditorExport(output)
        saveFormatted.launch(Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = output.mime
            putExtra(Intent.EXTRA_TITLE, filename)
        })
    }
    LaunchedEffect(s.running, project?.id, s.preparedClassicCleanup) {
        if (!s.running) vm.takeClassicCleanup(project?.id)?.let {
            saveFormattedFile(it, shortName + ".cleaned.ja.srt")
        }
    }
    fun shareFormattedFile(output: StudioEditorExport) {
        scope.launch {
            try {
                val send = stageStudioSubtitleShare(context, shortName, output)
                context.startActivity(Intent.createChooser(send, "Share subtitles"))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                editorSnackbar.showSnackbar("Could not share subtitles. Try Save file instead.")
            }
        }
    }
    BackHandler(section != StudioSection.STUDIO || (project != null && available)) {
        if (section != StudioSection.STUDIO) section = StudioSection.STUDIO else vm.home()
    }
    StudioAppearanceTheme(appearance) {
        Scaffold(
            containerColor = StudioBase,
            bottomBar = {
                Column {
                    // Scaffold reserves this host's actual height, including wrapped text.
                    // Export's scroll viewport and its buttons never sit behind a notice.
                    if (section == StudioSection.EXPORT)
                        SnackbarHost(editorSnackbar, Modifier.fillMaxWidth())
                    if (liveJob) {
                        StudioLiveJobStrip(s.stage, s.progress, s.downloading, onDetails = { jobDetails = true })
                        StudioJobActions(s, vm::togglePause, vm::cancel, vm::stopModelDownloads)
                    }
                    StudioNavigation(section) { section = it }
                }
            },
            topBar = {
                if (!studioEditorVisible && section != StudioSection.PIPELINE) {
                    val barProject = if (section == StudioSection.STUDIO) project else null
                    StudioWorkspaceBar(barProject, available, overlay, vm::home,
                        jobTitle = if (section != StudioSection.STUDIO) section.label else null,
                        onTheme = { themePicker = true }) { overlay = !overlay }
                }
            }
        ) { pad ->
            Box(Modifier.fillMaxSize().padding(pad)) {
                if (section == StudioSection.PIPELINE) {
                    Column(Modifier.fillMaxSize()) {
                        Box(Modifier.weight(1f)) {
                            StudioPipelineWorkspace(s, vm::setPreset, vm::setSensitivity, vm::setSecondPreset,
                                vm::setSecondSensitivity, vm::setMergeStrategy, vm::saveNamedPreset, vm::loadNamedPreset,
                                vm::setChronosDropNonverbal, vm::setChronosAlignment, vm::selectChronosWhisperTiming, vm::selectChronosCombinedTiming, onSemanticScenes = vm::setSemanticScenes, onAuditokScenes = vm::selectAuditokScenes, onModelBackups = { modelBackups = true },
                                onCopyDebugLog = ::copyDebugLog) {
                                section = StudioSection.STUDIO
                            }
                        }
                        if (owned != null) {
                            StudioOwnedFixtureFactory.Controls(owned, available, ::startModelDownloads)
                        } else if (!s.modelsReady) Button(onClick = ::startModelDownloads, enabled = available,
                            modifier = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp)) { Text(speechDownloadAction) }
                    }
                    SnackbarHost(editorSnackbar, Modifier.align(Alignment.BottomCenter))
                } else if (section == StudioSection.QUEUE) {
                    StudioQueueScreen(batch, s.queueActive, s.jobControl, s.queuePauseRequested,
                        onAdd = { mode ->
                            batchMode = mode
                            multiPicker.launch(if (mode == StudioQueueMode.VIDEO) arrayOf("video/*") else arrayOf("audio/*"))
                        },
                        onStart = { vm.runBatch(); maybeAskForJobNotifications() },
                        onPause = vm::togglePause, onPauseAfterFile = vm::pauseBatchAfterCurrent, onRetry = vm::retryBatch, onRemove = vm::removeBatch,
                        onOpenCompleted = { id ->
                            if (available) {
                                vm.openProjectById(id)
                                section = StudioSection.STUDIO
                            }
                        }, busyElsewhere = !available && !s.queueActive, stage = s.stage,
                        progress = s.progress, jobInfo = s.info, jobError = s.error,
                        onCancelCurrent = if (s.queueActive && s.jobControl != StudioJobControl.STOPPING) vm::cancel else null) {
                        TextButton(onClick = ::copyDebugLog) { Text("Copy debug log") }
                        if (s.queueActive && jobMonitor) StudioPerformanceMonitor()
                        if (s.queueActive && !notificationAllowed) TextButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        }) { Text("Enable queue notifications") }
                        else if (s.queueActive && !tracking) TextButton(onClick = { vm.trackRunningJob(explicit = true) }) { Text("Track in notifications") }
                        if (s.queueActive) s.liveTranscript?.let { StudioLiveTranscriptCard(it) }
                        StudioJobConsole(s.jobTrace)
                    }
                } else if (section == StudioSection.EXPORT) {
                    StudioExportWorkspace(project, s.projects, s.cues, s.hasRawJapanese, s.hasAudio, available,
                        onChoose = vm::open, onGoStudio = { section = StudioSection.STUDIO },
                        onSave = { saveFormattedFile(it) }, onShare = ::shareFormattedFile,
                        onRaw = { saveRaw.launch(shortName + ".raw.ja.srt") },
                        onWav = { saveAudio.launch(audioExportName) },
                        onClean = vm::prepareClassicCleanup,
                        canBackUpEnglish = s.englishIssue == null,
                        onBackupProject = { project?.let { backupProjectId = it.id; projectBackupFolder.launch(null) } },
                        onRestoreProject = { projectRestoreFile.launch(arrayOf("*/*")) },
                        translationActions = translationActions)
                } else if (project != null && project.mode.subtitleOnly) {
                    key(project.id) {
                        StudioSubtitleOnlyScreen(project, s.cues, available, onBack = vm::home,
                            saving = s.savingSubtitleCue,
                            onSubmitCue = { index, expected, text ->
                                vm.submitSubtitleCue(project.id, index, expected, text)
                            }, onSaveOriginal = if (s.hasRawJapanese) { { saveRaw.launch(shortName + ".raw.ja.srt") } } else null,
                            translationActions = translationActions)
                    }
                    SnackbarHost(editorSnackbar, Modifier.align(Alignment.BottomCenter))
                } else if (editorVisible) {
                    key(project.id) {
                        StudioEditor(source = Uri.parse(project.uri), isVideo = project.mode.video,
                            wav = if (s.hasAudio) vm.audioPath(project) else null, cues = s.cues,
                            onCuesChanged = vm::updateCues, projectKey = project.id,
                            undoEnabled = s.mediaEditHistory.undo.isNotEmpty(), redoEnabled = s.mediaEditHistory.redo.isNotEmpty(),
                            onUndo = vm::undoMediaEdit, onRedo = vm::redoMediaEdit,
                            onExportFormat = { saveFormattedFile(it) },
                            onExport = { saveSrt.launch(shortName + ".ja.srt") },
                            projectTitle = project.title,
                            onBack = if (available) vm::home else null,
                            onProjectTools = { projectTools = true },
                            onSaveRawJapanese = if (s.hasRawJapanese && available) {
                                { saveRaw.launch(shortName + ".raw.ja.srt") }
                            } else null,
                            onShareFormat = ::shareFormattedFile, subtitleActions = translationActions)
                    }
                    if (overlay) ModalBottomSheet(onDismissRequest = { overlay = false },
                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
                        Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState())
                            .padding(horizontal = 14.dp).padding(bottom = 14.dp)) {
                            StudioPerformanceMonitor()
                            TextButton(onClick = ::copyDebugLog) { Text("Copy debug log") }
                        }
                    }
                    SnackbarHost(editorSnackbar, Modifier.align(Alignment.BottomCenter))
                } else {
                    if (project == null) {
                        StudioWorkspaceScreen(s.projects, onImport = { mode ->
                            if (available) {
                                nextMode = mode.name
                                picker.launch(when {
                                    mode.subtitleOnly -> arrayOf("application/x-subrip", "application/srt", "text/plain", "application/octet-stream")
                                    mode.video -> arrayOf("video/*")
                                    else -> arrayOf("audio/*")
                                })
                            }
                        }, onOpen = { p -> if (available) vm.open(p) },
                            onSettings = { section = StudioSection.PIPELINE }, canChangeProject = available,
                            liveTranscript = s.liveTranscript,
                            feedback = { StudioTaskFeedback(s, vm::cancel, showRunning = !liveJob) })
                    } else Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        StudioTaskFeedback(s, vm::cancel, showRunning = !liveJob)
                        s.liveTranscript?.let { StudioLiveTranscriptCard(it) }
                        if (!liveJob && s.jobTrace.isNotEmpty()) TextButton(onClick = { jobDetails = true }) { Text("Last job details") }
                        if (s.storageAudioCount > 0) TextButton(onClick = { clear = true }, enabled = available) {
                            Text("Clear cached audio (" + s.storageAudioCount + ")")
                        }
                        if (project != null) {
                            val needsModel = project.mode != StudioMode.EXTRACT && !s.modelsReady
                            Column(Modifier.padding(top = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(project.mode.title, color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelMedium)
                                Text(project.title, style = MaterialTheme.typography.headlineSmall,
                                    fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                Text(if (s.hasAudio) "Recovery audio available" else "Audio track " + (project.track + 1),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                            }
                            if (sharedVideoWav) {
                                Text(s.savedExtractedWav?.let { "Music / Studio Subtitle / $it" }
                                    ?: if (s.hasAudio) "No saved copy in Music / Studio Subtitle." else "Audio will be saved to Music / Studio Subtitle after extraction.",
                                    style = MaterialTheme.typography.bodySmall)
                            }
                            s.audioSaveWarning?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                            wavAction?.let { label ->
                                OutlinedButton(onClick = ::manageProjectWav, enabled = available,
                                    modifier = Modifier.fillMaxWidth()) { Text(label) }
                            }
                            if (project.mode != StudioMode.EXTRACT) {
                                ModelCard(s, ::startModelDownloads, onPresets = { section = StudioSection.PIPELINE })
                            }
                            if (!needsModel && (project.mode != StudioMode.EXTRACT || !s.hasAudio)) {
                                Button(onClick = { if (s.savedCues) rerun = true else runMediaJob() },
                                    enabled = available, modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
                                    Text(when {
                                        project.mode == StudioMode.EXTRACT -> "Extract audio"
                                        s.savedCues -> "Transcribe again"
                                        s.hasAudio -> "Transcribe saved audio"
                                        else -> "Transcribe"
                                    }, fontWeight = FontWeight.Bold)
                                }
                            }
                            if (!s.savedCues && (project.mode == StudioMode.VIDEO || project.mode == StudioMode.AUDIO)) {
                                StudioClassicPreviewCard(enabled = available, onRun = {
                                    vm.startClassicPreview()
                                    maybeAskForJobNotifications()
                                }, onRunLong = {
                                    vm.startClassicLongPreview()
                                    maybeAskForJobNotifications()
                                }, onRunBalanced = if ((context.applicationInfo.flags and
                                    android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0) ({
                                    vm.startClassicBalancedPreview()
                                    maybeAskForJobNotifications()
                                }) else null)
                            }
                            if ((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
                                (project.mode == StudioMode.VIDEO || project.mode == StudioMode.AUDIO)) {
                                StudioFidelityProjectAction(available, s.fidelityTinyQa) { vm.startClassicFidelityTinyQa(); maybeAskForJobNotifications() }
                                StudioClassicFasterInputCard(enabled = available, onConfirm = {
                                    vm.startClassicFasterInputPlan()
                                    maybeAskForJobNotifications()
                                }, onRunQa = {
                                    vm.startClassicFasterRawQa()
                                    maybeAskForJobNotifications()
                                }, qaStatus = s.fasterQaStatus, qaRawText = s.fasterQaRawText)
                                StudioClassicFastInputCard(enabled = available, onConfirm = { sensitivity ->
                                    vm.startClassicFastInputPlan(sensitivity)
                                    maybeAskForJobNotifications()
                                }, onRunQa = { sensitivity ->
                                    vm.startClassicFastRawQa(sensitivity)
                                    maybeAskForJobNotifications()
                                }, qaStatus = s.fastQaStatus, qaRawText = s.fastQaRawText)
                            }
                            Text("Studio Subtitle keeps finished extraction for recovery, so you can skip it next time.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }
        s.mediaEdit?.let { edit ->
            val retry = edit.phase == StudioMediaEditPhase.DURABLE_RETRY || edit.phase == StudioMediaEditPhase.MEMORY_RETRY
            val writing = edit.phase == StudioMediaEditPhase.WRITING
            AlertDialog(onDismissRequest = {}, title = { Text(when (edit.phase) {
                StudioMediaEditPhase.WRITING -> "Checking edits…"
                StudioMediaEditPhase.CONFLICT -> "Saved subtitles changed"
                StudioMediaEditPhase.DAMAGED -> "Edit draft could not be read"
                else -> "Subtitle save not confirmed"
            }) }, text = { Text(if (edit.couldNotDiscard) "Could not discard the draft. Check available storage and try again."
                else when (edit.phase) {
                    StudioMediaEditPhase.WRITING -> "Checking the saved Japanese track."
                    StudioMediaEditPhase.DURABLE_RETRY -> "Your draft is kept in this project. Retry to save it as the Japanese track."
                    StudioMediaEditPhase.MEMORY_RETRY -> "Your draft is only in memory. Keep Studio Subtitle open, check available storage, and retry."
                    StudioMediaEditPhase.CONFLICT -> "The Japanese track changed since this draft was made. The newer saved track will not be overwritten."
                    StudioMediaEditPhase.DAMAGED -> "The recovery draft cannot be verified. Discard it to use the saved subtitles."
                }) }, confirmButton = {
                if (retry) TextButton(onClick = vm::retryMediaEdit) { Text("Retry save") }
            }, dismissButton = {
                if (!writing) TextButton(onClick = vm::discardMediaEdit) { Text("Discard draft") }
            })
        }
        if (deleteWav && project != null && s.savedExtractedWav != null) AlertDialog(
            onDismissRequest = { deleteWav = false },
            title = { Text("Delete saved WAV?") },
            text = { Text("Remove ${s.savedExtractedWav} from Music. The original media and cached audio stay in place.") },
            confirmButton = { TextButton(onClick = { deleteWav = false; vm.deleteExtractedWav(project.id) }, enabled = available) { Text("Delete WAV") } },
            dismissButton = { TextButton(onClick = { deleteWav = false }) { Text("Cancel") } },
        )
        if (overlay && !studioEditorVisible) ModalBottomSheet(onDismissRequest = { overlay = false },
                        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
            Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 14.dp).padding(bottom = 14.dp)) {
                StudioPerformanceMonitor()
                TextButton(onClick = ::copyDebugLog) { Text("Copy debug log") }
            }
        }
        if (projectTools && project != null) ModalBottomSheet(onDismissRequest = { projectTools = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Project tools", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                if ((context.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0 &&
                    (project.mode == StudioMode.VIDEO || project.mode == StudioMode.AUDIO)) {
                    StudioFidelityProjectAction(available, s.fidelityTinyQa) {
                        projectTools = false; vm.startClassicFidelityTinyQa(); maybeAskForJobNotifications()
                    }
                }
                TextButton(onClick = { projectTools = false; section = StudioSection.PIPELINE }, enabled = available) { Text("Transcription presets") }
                if (!s.modelsReady) TextButton(onClick = { projectTools = false; startModelDownloads() },
                    enabled = available) { Text(speechDownloadAction) }
                s.audioSaveWarning?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                wavAction?.let { label ->
                    TextButton(onClick = { projectTools = false; manageProjectWav() }, enabled = available) { Text(label) }
                }
                if (s.hasRawJapanese) TextButton(onClick = { projectTools = false; saveRaw.launch(shortName + ".raw.ja.srt") },
                    enabled = available) { Text("Save Raw Japanese SRT") }
                else if (s.savedCues) Text("Transcribe again to capture a raw Japanese version.",
                    style = MaterialTheme.typography.bodySmall)
                if (s.cues.any { it.text.isNotBlank() }) TextButton(onClick = {
                    projectTools = false
                    startTranslation()
                }, enabled = available && s.englishIssue == null) { Text("Translate to English") }
                TextButton(onClick = { projectTools = false; rerun = true },
                    enabled = available && s.modelsReady) { Text("Transcribe again") }
                TextButton(onClick = { projectTools = false; themePicker = true }) { Text("App theme") }
                TextButton(onClick = ::copyDebugLog) { Text("Copy debug log") }
                if (s.jobTrace.isNotEmpty()) TextButton(onClick = { projectTools = false; jobDetails = true }) {
                    Text("Pipeline console")
                }
                TextButton(onClick = { overlay = !overlay; projectTools = false }) {
                    Text(if (overlay) "Hide performance overlay" else "Show performance overlay")
                }
            }
        }
        if (modelBackups) ModalBottomSheet(onDismissRequest = { modelBackups = false }) {
            Column(Modifier.fillMaxWidth().heightIn(max = 620.dp).verticalScroll(rememberScrollState())
                .padding(horizontal = 12.dp).padding(bottom = 12.dp)) {
                StudioModelBackupPanel(backupAssets, available,
                    onRestore = { restoreModelPicker.launch(arrayOf("*/*")) },
                    onBackup = {
                        modelBackupKeys = arrayListOf(it.key)
                        backupFolderPicker.launch(null)
                    }, onBackupAll = {
                        modelBackupKeys = ArrayList(backupAssets.map { it.key })
                        backupFolderPicker.launch(null)
                    })
                TextButton(onClick = { modelBackups = false }) { Text("Done") }
            }
        }
        if (confirmSpeechRepair) {
            val reviewed = rememberSaveable { vm.reviewModelRepairs(s.damagedSpeechModels) }
            AlertDialog(
                onDismissRequest = { confirmSpeechRepair=false },
                title = { Text("Replace damaged speech models?") },
                text = {
                    val labels=StudioPreset.allFiles.filter { it.name in reviewed }.joinToString { StudioSpeechFiles.label(it) }
                    val mb=(s.speechDownloadBytes+999999L)/1000000L
                    Text("Needs repair: "+labels+". Download up to "+mb+" MB for damaged or missing selected files. " +
                        "Studio checks a replacement before installing it. Other models and your subtitles stay untouched. You can also restore a verified backup.")
                },
                confirmButton = { TextButton(onClick = {
                    confirmSpeechRepair=false
                    vm.modelSetup(reviewed);maybeAskForJobNotifications()
                }, enabled = available && reviewed.isNotEmpty()) { Text("Replace model files") } },
                dismissButton = { TextButton(onClick = { confirmSpeechRepair=false }) { Text("Not now") } }
            )
        }
        if (confirmTranslatorDownload) {
            val reviewed = rememberSaveable {
                vm.reviewModelRepairs(if (s.translationModelDamaged) listOf(StudioTranslationModel.file.name) else emptyList())
            }
            val replacing = StudioTranslationModel.file.name in reviewed
            AlertDialog(
                onDismissRequest = { confirmTranslatorDownload = false },
                title = { Text(if (replacing) "Replace the offline translator?" else "Download the offline translator?") },
                text = {
                    val size = "${StudioTranslationModel.label} · ${(StudioTranslationModel.file.bytes + 500000) / 1000000} MB."
                    Text(if (replacing) "$size The installed file could not be verified. Studio will check its replacement before installing it. Your subtitles stay on your phone. You can restore a verified model backup instead."
                        else "$size After this one-time download, translation runs on your phone without uploading subtitles.")
                },
                confirmButton = { TextButton(onClick = {
                    confirmTranslatorDownload = false
                    vm.downloadTranslationModel(reviewed)
                    maybeAskForJobNotifications()
                }, enabled = available) { Text(if (replacing) "Replace model" else "Download model") } },
                dismissButton = { TextButton(onClick = { confirmTranslatorDownload = false }) { Text("Not now") } },
            )
        }
        if (translationOptions) ModalBottomSheet(onDismissRequest = { translationOptions = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(bottom = 20.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Translation settings", style = MaterialTheme.typography.titleLarge)
                Text("Previous Japanese lines help with context. They do not get included in the current English cue.",
                    style = MaterialTheme.typography.bodyMedium)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(0, 2, 4).forEach { n ->
                        FilterChip(selected = translationContext == n, onClick = { translationContext = n },
                            label = { Text(if (n == 0) "Off" else "$n lines") })
                    }
                }
                TextButton(onClick = { translationOptions = false }) { Text("Done") }
            }
        }
        val savedEnglish = s.englishTrack
        if (englishPreview && savedEnglish != null) ModalBottomSheet(onDismissRequest = { englishPreview = false }) {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 570.dp), contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text(if (s.englishStale) "Earlier English track" else "English track", style = MaterialTheme.typography.titleLarge)
                    if (s.englishStale) Text("This track predates the latest Japanese edits.", style = MaterialTheme.typography.bodySmall)
                    TextButton(enabled = available, onClick = {
                        englishPreview = false
                        chooseEnglishExport()
                    }) { Text(if (s.englishStale) "Save previous English SRT" else "Save English SRT") }
                }
                itemsIndexed(savedEnglish.cues) { _, cue ->
                    Text(editorTime(cue.startMs), color = StudioBlue, style = MaterialTheme.typography.labelSmall)
                    Text(cue.text, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        if (themePicker) ModalBottomSheet(onDismissRequest = { themePicker = false }) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 20.dp)) {
                StudioThemePicker(appearance) { next -> appearance = next; next.save(context) }
            }
        }
        if (jobDetails) ModalBottomSheet(onDismissRequest = { jobDetails = false }) {
            if (liveJob) {
                Column(Modifier.fillMaxWidth()) {
                    TextButton(onClick = { jobDetails = false }, modifier = Modifier.align(Alignment.End).padding(end = 12.dp)) {
                        Text("Back to workspace")
                    }
                    StudioJobActions(s, vm::togglePause, vm::cancel, vm::stopModelDownloads)
                    StudioProgressScreen(stage = s.stage, progress = s.progress,
                        onCancel = null,
                        modifier = Modifier.heightIn(max = 550.dp),
                        notificationAvailable = notificationAllowed && tracking,
                        startedMs = s.jobStartedMs, download = s.downloading, translateOnly = s.translating,
                        modelCopy = s.modelCopyActive,
                        extractOnly = project?.mode == StudioMode.EXTRACT && !s.downloading) {
                        Row {
                            TextButton(onClick = ::copyDebugLog) { Text("Copy debug log") }
                            TextButton(onClick = { jobMonitor = !jobMonitor }) {
                                Text(if (jobMonitor) "Hide stats" else "Show stats")
                            }
                        }
                        s.liveTranscript?.let { StudioLiveTranscriptCard(it) }
                        if (jobMonitor) StudioPerformanceMonitor()
                        if (!notificationAllowed) TextButton(onClick = {
                            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        }) { Text("Enable progress notifications") }
                        else if (!tracking) TextButton(onClick = { vm.trackRunningJob(explicit = true) }) { Text("Track in notifications") }
                        StudioJobConsole(s.jobTrace)
                    }
                }
            } else {
                Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()).padding(14.dp)) {
                    TextButton(onClick = { jobDetails = false }, modifier = Modifier.align(Alignment.End)) { Text("Back to workspace") }
                    TextButton(onClick = ::copyDebugLog) { Text("Copy debug log") }
                    StudioJobConsole(s.jobTrace, all = true)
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
        if (clear) AlertDialog(onDismissRequest = { clear = false }, title = { Text("Clear recovery audio?") },
            text = { Text("Your subtitle edits and exported audio will stay. Unfinished projects may need to extract again.") },
            confirmButton = { TextButton(onClick = { clear = false; vm.clearAudio() }) { Text("Clear") } },
            dismissButton = { TextButton(onClick = { clear = false }) { Text("Keep") } })
        if (rerun) AlertDialog(onDismissRequest = { rerun = false }, title = { Text("Transcribe again?") },
            text = { Text("A run that produces subtitles replaces your current subtitles, including manual edits. If no usable lines remain, your saved tracks are kept. Export the current SRT first if you want a copy.") },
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
private fun StudioTaskFeedback(s: StudioState, cancel: () -> Unit, showRunning: Boolean) {
    if (!(showRunning && s.running) && s.error == null && s.info == null) return
    Surface(Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.surface, shape = RoundedCornerShape(12.dp),
        border = BorderStroke(1.dp, StudioStroke)) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            if (showRunning && s.running) ProgressStrip(s.stage, s.progress, cancel)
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
            Text(if (s.damagedSpeechModels.isNotEmpty()) "A selected speech model needs repair."
                else if (s.speechModelsVerified) "Models verified for offline use"
                else if (s.modelsReady) "Studio will check the local model files before transcription."
                else "One-time setup · " + listOfNotNull(s.preset, s.secondPreset).distinct()
                    .sumOf { it.sizeMb } + " MB for selected weights, plus speech detection models")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(onClick = onPresets) { Text(if (s.running || s.downloading) "View preset" else "Choose preset") }
                if (!s.modelsReady) TextButton(onClick = download, enabled = !s.running && !s.downloading) {
                    Text(if (s.damagedSpeechModels.isEmpty()) "Download models" else "Repair models")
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

@Composable
private fun StudioJobActions(state: StudioState, onPause: () -> Unit, onStop: () -> Unit, onStopDownloads: () -> Unit) {
    if (state.downloading) {
        var confirm by remember(state.jobStartedMs) { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(if (state.downloadStopping) "Stopping downloads…" else "Continues in background",
                Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = { confirm = true }, enabled = !state.downloadStopping) { Text("Stop downloads") }
        }
        if (confirm && !state.downloadStopping) AlertDialog(onDismissRequest = { confirm = false },
            title = { Text("Stop model downloads?") },
            text = { Text("Verified models are kept. Unfinished files are discarded and will start from the beginning if you download them again.") },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Keep downloading") } },
            confirmButton = { TextButton(onClick = { confirm = false; onStopDownloads() }) { Text("Discard unfinished") } })
        return
    }
    if (!state.backgroundWork) return
    val phase = state.jobControl
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        when (phase) {
            StudioJobControl.PAUSING -> Text("Pausing…", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            StudioJobControl.PAUSED -> Text("Paused", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            StudioJobControl.STOPPING -> Text("Stopping…", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            else -> Spacer(Modifier.weight(1f))
        }
        if (phase == StudioJobControl.RUNNING || phase == StudioJobControl.PAUSED || phase == StudioJobControl.PAUSING) {
            TextButton(onClick = onPause) { Text(if (phase == StudioJobControl.RUNNING) "Pause" else "Resume") }
        }
        TextButton(onClick = onStop, enabled = phase != StudioJobControl.STOPPING) { Text("Stop") }
    }
}
