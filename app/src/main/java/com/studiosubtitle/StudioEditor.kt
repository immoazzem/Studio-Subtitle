/*
 * Studio Subtitle: a native editor, informed by the supplied Android UX prototype.
 * Playback, waveform and cue timings come from the selected media/job.
 */
package com.studiosubtitle

import android.content.Context
import android.graphics.SurfaceTexture
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.view.Surface
import android.view.TextureView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.LifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

@Composable
fun StudioEditor(
    source: Uri,
    isVideo: Boolean,
    wav: File?,
    cues: List<Cue>,
    onCuesChanged: (List<Cue>) -> Boolean,
    onExportFormat: ((StudioEditorExport) -> Unit)? = null,
    projectKey: String? = null,
    onExport: () -> Unit,
    projectTitle: String = "Studio Subtitle",
    onBack: (() -> Unit)? = null,
    onProjectTools: (() -> Unit)? = null,
    onShareFormat: ((StudioEditorExport) -> Unit)? = null,
    onSaveRawJapanese: (() -> Unit)? = null,
    subtitleActions: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    val identity = remember(source, projectKey) {
        MessageDigest.getInstance("SHA-256").digest((projectKey ?: source.toString()).toByteArray())
            .joinToString("") { "%02x".format(it.toInt() and 255) }
    }
    val design = remember(identity) { EditorDesignPrefs(context.applicationContext, identity) }
    var style by remember(identity) { mutableStateOf(design.style()) }
    var captionX by remember(identity) { mutableStateOf(design.x()) }
    var captionY by remember(identity) { mutableStateOf(design.y()) }
    var safe by remember(identity) { mutableStateOf(design.safe()) }
    var highlighted by remember(identity) { mutableStateOf(design.highlight()) }
    var accent by remember(identity) { mutableStateOf(design.accent()) }
    var pop by remember(identity) { mutableStateOf(design.pop()) }
    var tab by remember(source) { mutableStateOf("Script") }
    var zoom by remember(source) { mutableStateOf(false) }
    var zoomCenter by remember(source) { mutableLongStateOf(0L) }
    var exporting by remember(source) { mutableStateOf(false) }
    var cleanDialog by remember(source) { mutableStateOf(false) }
    val playback = remember(source) { StudioPlayback() }
    val undo = remember(source) { mutableStateListOf<List<Cue>>() }
    val redo = remember(source) { mutableStateListOf<List<Cue>>() }
    var lastConfirmed by remember(source) { mutableStateOf(cues) }
    // An Undo/Redo tap moves history only when its requested list actually commits.
    var historyDirection by remember(source) { mutableStateOf(0) }
    LaunchedEffect(cues) {
        if (lastConfirmed != cues) {
            when {
                historyDirection == -1 && undo.lastOrNull() == cues -> {
                    undo.removeAt(undo.lastIndex); redo.add(lastConfirmed)
                }
                historyDirection == 1 && redo.lastOrNull() == cues -> {
                    redo.removeAt(redo.lastIndex); undo.add(lastConfirmed)
                }
                else -> {
                    if (undo.size >= 30) undo.removeAt(0)
                    undo.add(lastConfirmed); redo.clear()
                }
            }
            lastConfirmed = cues
            historyDirection = 0
        }
    }
    var editing by remember(source) { mutableStateOf<Int?>(null) }
    var draft by remember(source) { mutableStateOf<Cue?>(null) }
    var selected by remember(source) { mutableStateOf<Int?>(null) }
    var waveform by remember(source, wav) { mutableStateOf<FloatArray?>(null) }
    var dragPosition by remember(source) { mutableStateOf<Float?>(null) }
    val duration = maxOf(playback.duration, cues.maxOfOrNull { it.endMs } ?: 0L)
    val canSeek = playback.ready && playback.duration > 0L
    val at = dragPosition?.roundToLong() ?: playback.position
    val activeIndex = cues.indexOfFirst { at >= it.startMs && at < it.endMs }.takeIf { it >= 0 }
    val caption = activeIndex?.let { cues[it] }
    val fillerCount = remember(cues) { cues.count { studioIsFillerCue(it.text) } }
    val ratio = if (isVideo) playback.aspectRatio ?: (9f / 16f) else 3f
    val ratioText = if (!isVideo) "AUDIO" else when {
        playback.aspectRatio == null -> "VIDEO"
        abs(ratio - 9f / 16f) < .025f -> "9:16"
        abs(ratio - 16f / 9f) < .06f -> "16:9"
        abs(ratio - 1f) < .04f -> "1:1"
        else -> "VIDEO"
    }
    LaunchedEffect(design, style, captionX, captionY, safe, highlighted, accent, pop) {
        delay(160)
        design.save(style, captionX, captionY, safe, highlighted, accent, pop)
    }
    DisposableEffect(design) { onDispose {
        design.save(style, captionX, captionY, safe, highlighted, accent, pop)
    } }

    DisposableEffect(context, source) {
        playback.open(context, source)
        val lifecycle = (context as? LifecycleOwner)?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) playback.pause()
        }
        lifecycle?.addObserver(observer)
        onDispose {
            lifecycle?.removeObserver(observer)
            playback.close()
        }
    }
    LaunchedEffect(playback) {
        while (true) {
            playback.poll()
            delay(90)
        }
    }
    LaunchedEffect(wav) {
        waveform = if (wav?.isFile == true) withContext(Dispatchers.IO) {
            try { sampleEditorWaveform(wav) } catch (_: IOException) { null }
        } else null
    }

    fun update(next: List<Cue>): Boolean {
        if (next == cues) return true
        if (!onCuesChanged(next)) return false
        historyDirection = 0
        return true
    }

    val scriptScroll = rememberLazyListState()
    val selection = if (playback.playing) activeIndex ?: selected else selected ?: activeIndex
    val selectedCue = cues.getOrNull(selection ?: -1)
    LaunchedEffect(selection, tab, playback.playing) {
        // Follow playback only when the current cue leaves the independently scrolling deck.
        if (playback.playing && tab == "Script" && selection != null &&
            scriptScroll.layoutInfo.visibleItemsInfo.none { it.index == selection }) {
            scriptScroll.scrollToItem(selection)
        }
    }
    fun selectAt(target: Long, reframe: Boolean = false) {
        playback.seek(target)
        selected = cues.indexOfFirst { target >= it.startMs && target < it.endMs }.takeIf { it >= 0 }
        if (reframe && zoom) zoomCenter = target
    }
    fun splitSelected() {
        val index = selection ?: return
        val parts = studioSplitCue(cues[index], at) ?: return
        update(cues.take(index) + parts + cues.drop(index + 1))
        selected = index
    }
    fun mergeSelected() {
        val index = selection ?: return
        if (index >= cues.lastIndex) return
        val first = cues[index]
        val next = cues[index + 1]
        val merged = Cue(minOf(first.startMs, next.startMs), maxOf(first.endMs, next.endMs),
            listOf(first.text, next.text).filter { it.isNotBlank() }.joinToString("\n"))
        update(cues.take(index) + merged + cues.drop(index + 2))
        selected = index
    }
    BoxWithConstraints(Modifier.fillMaxSize().background(StudioBase).imePadding()) {
        // Match the prototype at phone proportions and leave a usable cue deck on smaller or landscape screens.
        val compactEdit = editing != null && maxHeight < 435.dp
        val timelineHeight = if (maxHeight >= 560.dp) 126.dp else if (maxHeight >= 370.dp) 104.dp else 82.dp
        val stageLimit = (maxHeight - timelineHeight - 48.dp - 40.dp - 140.dp).coerceAtLeast(45.dp)
        val stageHeight = minOf(if (isVideo) 332.dp else 124.dp, stageLimit)
        Column(Modifier.fillMaxSize()) {
            StudioEditorHeader(projectTitle, onBack, onProjectTools, undo.isNotEmpty(), redo.isNotEmpty(),
                cues.any { it.text.isNotBlank() } || onSaveRawJapanese != null,
                onUndo = {
                    undo.lastOrNull()?.let { if (onCuesChanged(it)) { historyDirection = -1; selected = null } }
                },
                onRedo = {
                    redo.lastOrNull()?.let { if (onCuesChanged(it)) { historyDirection = 1; selected = null } }
                },
                onExport = { exporting = true },
            )
            if (!compactEdit) StudioEditorCanvas(
                ratio = ratio, ratioText = ratioText, height = stageHeight, playing = playback.playing,
                caption = caption?.text ?: selectedCue?.text?.takeIf { tab != "Script" },
                style = style, x = captionX, y = captionY,
                onPosition = { x, y -> captionX = x; captionY = y },
                safe = safe, onSafe = { safe = !safe }, removable = fillerCount,
                onClean = { cleanDialog = true }, accent = accent.takeIf { highlighted && caption != null },
                pop = pop, activeCueStart = caption?.startMs, video = if (isVideo) ({
                    key(playback) {
                        AndroidView(
                            factory = { TextureView(it).also { view -> view.surfaceTextureListener = playback } },
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }) else null,
                previewError = playback.error,
            )
            if (!compactEdit) StudioTimeline(
                height = timelineHeight, samples = waveform, cues = cues, duration = duration,
                zoom = zoom, zoomCenter = zoomCenter, at = at,
                canSeek = canSeek, playing = playback.playing,
                selection = selection,
                onPlayPause = { playback.toggle() },
                onZoom = { zoomCenter = at; zoom = !zoom },
                onSeek = { selectAt(it) },
                onPreview = { dragPosition = it.toFloat() },
                onFinishScrub = { dragPosition?.let { selectAt(it.roundToLong()) }; dragPosition = null },
                onCancelScrub = { dragPosition = null },
                onJumpBack = { selectAt((at - 5_000).coerceAtLeast(0), true) },
                onJumpForward = { selectAt((at + 5_000).coerceAtMost(duration), true) },
            )
            StudioEditorTabs(tab) { name ->
                if (name != "Script" && selected == null && cues.isNotEmpty()) selected = activeIndex ?: 0
                tab = name
            }
            when (tab) {
                "Script" -> {
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().weight(1f),
                        state = scriptScroll,
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (subtitleActions != null) item { subtitleActions() }
                        if (cues.isEmpty()) item {
                            Column {
                                Text(if (onSaveRawJapanese != null) "No lines remained after cleanup. Raw Japanese is available."
                                    else "No captions yet. Select Add to write a cue.", color = StudioMuted,
                                    style = MaterialTheme.typography.bodyMedium)
                                if (onSaveRawJapanese != null)
                                    TextButton(onClick = onSaveRawJapanese) { Text("Save Raw Japanese SRT") }
                            }
                        }
                        itemsIndexed(cues) { index, cue ->
                            val shape = RoundedCornerShape(12.dp)
                            val active = index == selection
                            Column(
                                Modifier.fillMaxWidth().clip(shape)
                                    .background(if (active) StudioRaised else StudioPanel)
                                    .border(1.dp, if (active) StudioBlue.copy(alpha = .60f) else StudioStroke, shape)
                                    .clickable(role = Role.Button) {
                                        selected = index
                                        if (canSeek) {
                                            playback.seek(cue.startMs)
                                            if (zoom) zoomCenter = cue.startMs
                                        }
                                    }.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 9.dp),
                            ) {
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                    Text((index + 1).toString().padStart(2, '0'), color = StudioBlue,
                                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall,
                                        modifier = Modifier.background(StudioBlue.copy(alpha = .10f), RoundedCornerShape(4.dp))
                                            .padding(horizontal = 5.dp, vertical = 2.dp))
                                    Text("${editorTime(cue.startMs)} → ${editorTime(cue.endMs)}",
                                        Modifier.weight(1f).padding(start = 7.dp),
                                        color = StudioMuted, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                                    EditorIconButton("Edit cue ${index + 1}", EditorIcon.EDIT, 36.dp) {
                                        selected = index
                                        playback.pause()
                                        editing = index
                                    }
                                }
                                if (editing == index) {
                                    StudioCueInlineEditor(
                                        cue = cue,
                                        onDismiss = { editing = null },
                                        onDelete = {
                                            update(cues.filterIndexed { i, _ -> i != index })
                                            selected = null
                                            editing = null
                                        },
                                        onApply = { changed ->
                                            val rows = cues.mapIndexed { i, old -> if (i == index) changed else old }
                                            // A text-only edit must not reorder overlapping or nonchronological source rows.
                                            val next = if (changed.startMs == cue.startMs) rows else rows.sortedBy { it.startMs }
                                            if (update(next)) { selected = next.indexOf(changed); editing = null }
                                        },
                                    )
                                } else Text(cue.text.ifBlank { "(Empty cue)" }, Modifier.padding(end = 5.dp),
                                    color = StudioInk, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                    EditorRule()
                    Row(Modifier.fillMaxWidth().height(43.dp).background(StudioPanel).padding(horizontal = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        EditorButton("Split cue", EditorIcon.SPLIT, Modifier.weight(1f).height(42.dp),
                            enabled = selectedCue?.let { studioSplitCue(it, at) != null } == true, onClick = ::splitSelected)
                        EditorButton("Merge ↓", EditorIcon.MERGE, Modifier.weight(1f).height(42.dp),
                            enabled = selection != null && selection < cues.lastIndex, onClick = ::mergeSelected)
                        EditorIconButton("Add cue", EditorIcon.PLUS, 44.dp, enabled = duration > 0) {
                            val start = at.coerceIn(0L, duration - 1)
                            draft = Cue(start, minOf(start + 2000, duration), "")
                        }
                    }
                }
                "Style" -> LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(vertical = 10.dp)) {
                    item { StudioStylePanel(style) { style = it } }
                }
                else -> LazyColumn(Modifier.fillMaxWidth().weight(1f), contentPadding = PaddingValues(vertical = 10.dp)) {
                    item { StudioAnimatePanel(highlighted, accent, pop, { highlighted = it }, { accent = it }, { pop = it }) }
                }
            }
        }
    }
    if (cleanDialog) {
        AlertDialog(
            onDismissRequest = { cleanDialog = false }, title = { Text("Clean filler cues?") },
            text = { Text("Remove $fillerCount standalone filler cue(s). Dialogue containing these words is left alone. You can undo.") },
            confirmButton = { TextButton(onClick = {
                update(cues.filterNot { studioIsFillerCue(it.text) })
                selected = null
                cleanDialog = false
            }) { Text("Clean") } },
            dismissButton = { TextButton(onClick = { cleanDialog = false }) { Text("Cancel") } },
        )
    }
    if (exporting) StudioExportSheet(
        onClose = { exporting = false },
        formats = onExportFormat != null || onShareFormat != null,
        cues = cues, style = style, x = captionX, y = captionY, aspect = if (isVideo) ratio else 16f / 9f,
        onSave = { output ->
            exporting = false
            if (onExportFormat == null) onExport() else onExportFormat(output)
        },
        onShare = onShareFormat?.let { share -> { output -> exporting = false; share(output) } },
        onSaveRaw = onSaveRawJapanese?.let { save -> { exporting = false; save() } },
        allowNonSrtSave = onExportFormat != null,
    )
    draft?.let { cue ->
        CueEditDialog(
            cue = cue,
            onDismiss = { draft = null },
            onDelete = null,
            onApply = { changed ->
                val next = (cues + changed).sortedBy { it.startMs }
                selected = next.indexOf(changed)
                update(next)
                draft = null
            },
        )
    }

}

@Composable
private fun CueEditDialog(
    cue: Cue,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)?,
    onApply: (Cue) -> Unit,
) {
    var body by remember(cue) { mutableStateOf(cue.text) }
    var start by remember(cue) { mutableStateOf(editorTime(cue.startMs)) }
    var end by remember(cue) { mutableStateOf(editorTime(cue.endMs)) }
    val startMs = parseEditorTime(start)
    val endMs = parseEditorTime(end)
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (onDelete == null) "Add subtitle cue" else "Edit subtitle cue") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = body, onValueChange = { body = it },
                    label = { Text("Subtitle text") }, minLines = 2, maxLines = 5,
                )
                val trimmed = body.lines().joinToString("\n") {
                    it.trim().replace(Regex("[ \t]{2,}"), " ")
                }
                if (trimmed != body) TextButton(onClick = { body = trimmed }) { Text("Clean spacing") }
                if (body.isNotBlank() && body.any { it in 'ぁ'..'ヿ' || it in '一'..'龯' } &&
                    body.trim().last() !in "。！？?!…") {
                    TextButton(onClick = { body = body.trimEnd() + "。" }) { Text("Add Japanese full stop") }
                }
                OutlinedTextField(
                    value = start, onValueChange = { start = it },
                    label = { Text("Start (hh:mm:ss.mmm)") }, isError = startMs == null,
                    singleLine = true,
                )
                OutlinedTextField(
                    value = end, onValueChange = { end = it },
                    label = { Text("End (hh:mm:ss.mmm)") },
                    isError = endMs == null || (startMs != null && endMs <= startMs),
                    singleLine = true,
                )
                if (onDelete != null) TextButton(onClick = onDelete) { Text("Delete cue") }
            }
        },
        confirmButton = {
            TextButton(
                enabled = startMs != null && endMs != null && endMs > startMs && body.isNotBlank(),
                onClick = {
                    if (startMs != null && endMs != null) onApply(Cue(startMs, endMs, body.trim()))
                },
            ) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun StudioExportSheet(
    onClose: () -> Unit, formats: Boolean, cues: List<Cue>, style: StudioCaptionStyle,
    x: Float, y: Float, aspect: Float,
    onSave: (StudioEditorExport) -> Unit, onShare: ((StudioEditorExport) -> Unit)?,
    allowNonSrtSave: Boolean,
    onSaveRaw: (() -> Unit)?,
) {
    val hasRegularCues = cues.any { it.text.isNotBlank() }
    var selected by remember { mutableStateOf(StudioSidecar.SRT) }
    var result by remember(selected, cues, style, x, y, aspect) { mutableStateOf<Pair<StudioEditorExport, Int>?>(null) }
    LaunchedEffect(selected, cues, style, x, y, aspect) {
        result = withContext(Dispatchers.Default) {
            val file = studioSidecar(selected, cues, style, x, y, aspect)
            file to file.body.toByteArray(Charsets.UTF_8).size
        }
    }
    ModalBottomSheet(onDismissRequest = onClose, containerColor = StudioPanel, contentColor = StudioInk) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(11.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Export & delivery", fontWeight = FontWeight.Bold, style = MaterialTheme.typography.titleLarge)
                    Text("Subtitle file", color = StudioMuted, style = MaterialTheme.typography.bodySmall)
                }
                EditorIconButton("Close export", EditorIcon.CLOSE, click = onClose)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                StudioSidecar.entries.filter { formats || it == StudioSidecar.SRT }.forEach { type ->
                    EditorButton(type.name, modifier = Modifier.weight(1f).height(42.dp), selected = type == selected,
                        onClick = { selected = type })
                }
            }
            Row(Modifier.fillMaxWidth().background(StudioBase, RoundedCornerShape(8.dp)).padding(10.dp),
                horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("File size", color = StudioMuted, style = MaterialTheme.typography.labelMedium)
                Text(result?.let { studioSizeLabel(it.second) } ?: "Preparing…",
                    color = StudioBlue, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelMedium)
            }
            Text(when (selected) {
                StudioSidecar.SRT -> "Plain text and timing for most players."
                StudioSidecar.VTT -> "Plain text and timing for web players."
                StudioSidecar.ASS -> "Basic style and position. Playback support varies by player."
            }, color = StudioMuted, style = MaterialTheme.typography.bodySmall)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                EditorButton("Save file", EditorIcon.EXPORT, Modifier.weight(1f).height(46.dp), primary = true,
                    enabled = hasRegularCues && result != null && (allowNonSrtSave || selected == StudioSidecar.SRT),
                    onClick = { result?.first?.let(onSave) })
                if (onShare != null) EditorButton("Share", modifier = Modifier.weight(1f).height(46.dp),
                    enabled = hasRegularCues && result != null, onClick = { result?.first?.let(onShare) })
            }
            if (onSaveRaw != null) Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                EditorButton("Save Raw Japanese SRT", modifier = Modifier.fillMaxWidth().height(43.dp),
                    onClick = onSaveRaw)
                Text("First-pass recognizer output before cleanup or edits.", color = StudioMuted,
                    style = MaterialTheme.typography.bodySmall)
            }
            Text("Burned-in video is not supported.", color = StudioDim, style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.padding(bottom = 10.dp))
        }
    }
}

private fun studioSizeLabel(bytes: Int): String = when {
    bytes < 1_024 -> "$bytes B"
    bytes < 1_048_576 -> String.format(Locale.ROOT, "%.1f KiB", bytes / 1_024.0)
    else -> String.format(Locale.ROOT, "%.1f MiB", bytes / 1_048_576.0)
}

@Composable
private fun StudioTimeline(
    height: Dp, samples: FloatArray?, cues: List<Cue>, duration: Long,
    zoom: Boolean, zoomCenter: Long, at: Long, canSeek: Boolean, playing: Boolean,
    selection: Int?, onPlayPause: () -> Unit, onZoom: () -> Unit,
    onSeek: (Long) -> Unit, onPreview: (Long) -> Unit, onFinishScrub: () -> Unit,
    onCancelScrub: () -> Unit, onJumpBack: () -> Unit, onJumpForward: () -> Unit,
) {
    val timelineStroke = StudioStroke
    val timelineAccent = StudioBlue
    val span = if (zoom) (duration / 2).coerceAtLeast(1) else duration.coerceAtLeast(1)
    val windowStart = if (zoom) (zoomCenter - span / 2).coerceIn(0, (duration - span).coerceAtLeast(0)) else 0L
    val seekNow by rememberUpdatedState(onSeek)
    val previewNow by rememberUpdatedState(onPreview)
    val finishNow by rememberUpdatedState(onFinishScrub)
    val cancelNow by rememberUpdatedState(onCancelScrub)
    val snapPoints by rememberUpdatedState(remember(cues) {
        cues.flatMap { listOf(it.startMs, it.endMs) }.sorted().distinct()
    })
    fun pointsNear(value: Long, threshold: Long): Long {
        val idx = snapPoints.binarySearch(value)
        if (idx >= 0) return value
        val insertion = -idx - 1
        val nearest = listOfNotNull(snapPoints.getOrNull(insertion - 1), snapPoints.getOrNull(insertion))
            .minByOrNull { abs(it - value) }
        return nearest?.takeIf { abs(it - value) <= threshold } ?: value
    }
    Column(Modifier.fillMaxWidth().height(height).background(StudioBase)) {
        Column(Modifier.fillMaxWidth().weight(1f).padding(horizontal = 10.dp, vertical = 3.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(
                Modifier.fillMaxWidth().height(38.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                EditorTransportButton(playing, canSeek, onPlayPause)
                Column(Modifier.weight(1f)) {
                    Text(editorCompactTime(at), color = StudioInk, fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelLarge, maxLines = 1)
                    Text("/ ${editorCompactTime(duration)}", color = StudioDim, fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall, maxLines = 1)
                }
                EditorButton("−5s", modifier = Modifier.height(38.dp), enabled = canSeek, onClick = onJumpBack)
                EditorButton("+5s", modifier = Modifier.height(38.dp), enabled = canSeek, onClick = onJumpForward)
                EditorButton(if (zoom) "2×" else "1×", modifier = Modifier.height(38.dp), selected = zoom,
                    enabled = canSeek, onClick = onZoom)
            }
            val trackShape = RoundedCornerShape(8.dp)
            Box(Modifier.fillMaxWidth().weight(1f).clip(trackShape).background(StudioVoid)
                .border(1.dp, StudioStroke, trackShape)) {
                Canvas(
                    Modifier.fillMaxSize().semantics {
                        contentDescription = if (samples == null) "Subtitle timeline" else "Audio waveform and subtitle timeline"
                        if (canSeek && duration > 0) {
                            progressBarRangeInfo = ProgressBarRangeInfo(at.coerceIn(0L, duration).toFloat(), 0f..duration.toFloat())
                            setProgress { value -> seekNow(value.roundToLong()); true }
                        }
                    }.pointerInput(canSeek, windowStart, span) {
                        if (canSeek) detectTapGestures { p ->
                            val width = size.width.coerceAtLeast(1)
                            val time = windowStart + (span * (p.x / width).coerceIn(0f, 1f)).roundToLong()
                            seekNow(pointsNear(time, (span * 7 / width).coerceIn(12L, 240L)))
                        }
                    }.pointerInput(canSeek, windowStart, span) {
                        if (canSeek) detectHorizontalDragGestures(onDragEnd = { finishNow() }, onDragCancel = { cancelNow() }) { change, _ ->
                            change.consume()
                            val width = size.width.coerceAtLeast(1)
                            val time = windowStart + (span * (change.position.x / width).coerceIn(0f, 1f)).roundToLong()
                            previewNow(pointsNear(time, (span * 7 / width).coerceIn(12L, 240L)))
                        }
                    },
                ) {
                    val top = size.height * .10f
                    val split = size.height * .56f
                    val bottom = size.height * .92f
                    drawLine(timelineStroke, Offset(0f, split), Offset(size.width, split), .75.dp.toPx())
                    for (k in 1..3) {
                        val x = size.width * k / 4f
                        drawLine(timelineStroke.copy(alpha = .55f), Offset(x, 0f), Offset(x, size.height), .6.dp.toPx())
                    }
                    if (duration <= 0) return@Canvas
                    val waveCenter = (top + split) / 2
                    samples?.let { values ->
                        val slots = 92
                        val step = size.width / slots
                        for (i in 0 until slots) {
                            val time = windowStart + span * (i + .5f) / slots
                            val index = (time * values.size / duration).toInt().coerceIn(0, values.lastIndex)
                            val amplitude = ((split - top) * .46f * values[index]).coerceAtLeast(1f)
                            val px = (i + .5f) * step
                            drawLine(timelineAccent.copy(alpha = .66f), Offset(px, waveCenter - amplitude),
                                Offset(px, waveCenter + amplitude), strokeWidth = (step * .62f).coerceAtLeast(1f),
                                cap = androidx.compose.ui.graphics.StrokeCap.Round)
                        }
                    }
                    for ((index, cue) in cues.withIndex()) {
                        if (cue.endMs <= windowStart || cue.startMs >= windowStart + span) continue
                        val start = size.width * (cue.startMs - windowStart).coerceIn(0L, span).toFloat() / span
                        val end = size.width * (cue.endMs - windowStart).coerceIn(0L, span).toFloat() / span
                        val width = end - start - .8.dp.toPx()
                        if (width <= 0) continue
                        val active = selection == index
                        val location = Offset(start, split + 3.dp.toPx())
                        val dimensions = Size(width, (bottom - location.y).coerceAtLeast(1f))
                        drawRoundRect(timelineAccent.copy(alpha = if (active) .30f else .14f),
                            topLeft = location, size = dimensions, cornerRadius = CornerRadius(3.dp.toPx()))
                        if (active) drawRoundRect(timelineAccent.copy(alpha = .85f),
                            topLeft = location, size = dimensions, cornerRadius = CornerRadius(3.dp.toPx()),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(.85.dp.toPx()))
                    }
                    if (at in windowStart..(windowStart + span)) {
                        val playhead = size.width * (at - windowStart).toFloat() / span
                        drawLine(timelineAccent, Offset(playhead, 0f), Offset(playhead, size.height), strokeWidth = 1.dp.toPx())
                        drawCircle(timelineAccent, 3.dp.toPx(), Offset(playhead, 3.dp.toPx()))
                    }
                }
                if (samples == null) Text("No waveform", Modifier.align(Alignment.TopStart).padding(4.dp),
                    color = StudioDim, style = MaterialTheme.typography.labelSmall)
            }
        }
        EditorRule()
    }
}

private fun editorCompactTime(ms: Long): String {
    val time = editorTime(ms)
    return (if (ms < 3_600_000L) time.drop(3) else time).dropLast(1)
}

@Composable
private fun StudioCueInlineEditor(cue: Cue, onDismiss: () -> Unit, onDelete: () -> Unit, onApply: (Cue) -> Unit) {
    var text by remember(cue) { mutableStateOf(cue.text) }
    var timing by remember(cue) { mutableStateOf(false) }
    var start by remember(cue) { mutableStateOf(editorTime(cue.startMs)) }
    var end by remember(cue) { mutableStateOf(editorTime(cue.endMs)) }
    val startMs = parseEditorTime(start)
    val endMs = parseEditorTime(end)
    Column(Modifier.fillMaxWidth().padding(end = 6.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        OutlinedTextField(text, { text = it }, label = { Text("Caption text") },
            modifier = Modifier.fillMaxWidth(), maxLines = 4)
        if (timing) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(start, { start = it }, Modifier.weight(1f), label = { Text("Start") },
                singleLine = true, isError = startMs == null)
            OutlinedTextField(end, { end = it }, Modifier.weight(1f), label = { Text("End") },
                singleLine = true, isError = endMs == null || (startMs != null && endMs <= startMs))
        } else {
            val cleaner = text.lines().joinToString("\n") { it.trim().replace(Regex("[ \t]{2,}"), " ") }
            if (cleaner != text) EditorButton("Clean spacing", modifier = Modifier.height(34.dp), onClick = { text = cleaner })
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            EditorButton("Timing", modifier = Modifier.height(40.dp), selected = timing, onClick = { timing = !timing })
            TextButton(onClick = onDelete) { Text("Delete") }
            EditorIconButton("Cancel editing", EditorIcon.CLOSE, 36.dp, click = onDismiss)
            EditorButton("Save", modifier = Modifier.height(38.dp), primary = true,
                enabled = startMs != null && endMs != null && endMs > startMs && text.isNotBlank(),
                onClick = {
                    if (startMs != null && endMs != null) onApply(cue.copy(startMs = startMs, endMs = endMs, text = text.trim()))
                })
        }
    }
}

internal class EditorDesignPrefs(context: Context, private val id: String) {
    private val store = context.getSharedPreferences("studio-editor-style", Context.MODE_PRIVATE)
    private fun key(prop: String) = "$id.$prop"
    fun style(): StudioCaptionStyle {
        val look = runCatching { StudioLook.valueOf(store.getString(key("look"), "") ?: "") }
            .getOrDefault(StudioLook.CREATOR_POP)
        val d = StudioCaptionStyle.forLook(look)
        return d.copy(size = store.getInt(key("size"), d.size).coerceIn(11, 22),
            opacity = store.getInt(key("opacity"), d.opacity).coerceIn(0, 100),
            radius = store.getInt(key("radius"), d.radius).coerceIn(0, 20),
            foreground = store.getInt(key("fg"), d.foreground), caps = store.getBoolean(key("caps"), d.caps))
    }
    fun x() = store.getFloat(key("x"), .5f).coerceIn(.08f, .92f)
    fun y() = store.getFloat(key("y"), .68f).coerceIn(.10f, .90f)
    fun safe() = store.getBoolean(key("safe"), false)
    fun highlight() = store.getBoolean(key("highlight"), false)
    fun pop() = store.getBoolean(key("pop"), false)
    fun accent() = store.getInt(key("accent"), 0xFACC15)
    fun save(s: StudioCaptionStyle, x: Float, y: Float, safe: Boolean, highlighted: Boolean, accent: Int, pop: Boolean) {
        store.edit()
            .putString(key("look"), s.look.name).putInt(key("size"), s.size)
            .putInt(key("opacity"), s.opacity).putInt(key("radius"), s.radius)
            .putInt(key("fg"), s.foreground).putBoolean(key("caps"), s.caps)
            .putFloat(key("x"), x).putFloat(key("y"), y).putBoolean(key("safe"), safe)
            .putBoolean(key("highlight"), highlighted).putInt(key("accent"), accent)
            .putBoolean(key("pop"), pop).apply()
    }
}

private suspend fun sampleEditorWaveform(file: File): FloatArray? =
    RandomAccessFile(file, "r").use { raf ->
        if (raf.length() < 44) return@use null
        // This preview reads the canonical 44-byte PCM WAV written by StudioMedia.
        val header = ByteArray(44).also(raf::readFully)
        if (String(header, 0, 4, Charsets.US_ASCII) != "RIFF" ||
            String(header, 8, 4, Charsets.US_ASCII) != "WAVE" ||
            String(header, 36, 4, Charsets.US_ASCII) != "data") return@use null
        val declaredBytes = (0..3).fold(0L) { total, index ->
            total or ((header[40 + index].toLong() and 255) shl (index * 8))
        }
        val sampleCount = minOf(declaredBytes, raf.length() - 44) / 2
        if (sampleCount <= 0) return@use null
        val bars = minOf(208L, sampleCount).toInt()
        val peak = FloatArray(bars)
        val data = ByteArray(384)
        for (bucket in 0 until bars) {
            currentCoroutineContext().ensureActive()
            val begin = sampleCount * bucket / bars
            val end = sampleCount * (bucket + 1) / bars
            val window = (end - begin).coerceAtMost(data.size.toLong() / 2).toInt()
            // Four short windows per bucket keep memory and disk reads bounded for feature-length clips.
            for (slot in 0 until 4) {
                val offset = begin + (end - begin - window) * slot / 3
                raf.seek(44 + offset * 2)
                raf.readFully(data, 0, window * 2)
                for (j in 0 until window) {
                    val value = (data[j * 2].toInt() and 255) or (data[j * 2 + 1].toInt() shl 8)
                    peak[bucket] = maxOf(peak[bucket], abs(value) / 32768f)
                }
            }
        }
        peak
    }

private class StudioPlayback : TextureView.SurfaceTextureListener {
    var ready by mutableStateOf(false)
        private set
    var playing by mutableStateOf(false)
        private set
    var position by mutableLongStateOf(0L)
        private set
    var duration by mutableLongStateOf(0L)
        private set
    var aspectRatio by mutableStateOf<Float?>(null)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var player: MediaPlayer? = null
    private var surface: Surface? = null

    fun open(context: Context, uri: Uri) {
        close()
        error = null
        position = 0L
        duration = 0L
        aspectRatio = null
        val p = MediaPlayer()
        player = p
        try {
            p.setAudioAttributes(AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build())
            p.setOnVideoSizeChangedListener { _, width, height ->
                if (width > 0 && height > 0) aspectRatio = width.toFloat() / height
            }
            p.setOnPreparedListener {
                if (player === it) {
                    duration = it.duration.toLong().coerceAtLeast(0)
                    ready = true
                }
            }
            p.setOnCompletionListener {
                if (player === it) {
                    playing = false
                    position = duration
                }
            }
            p.setOnErrorListener { source, _, _ ->
                if (player === source) {
                    ready = false
                    playing = false
                    error = "Preview could not play this file. You can still edit or export subtitles."
                }
                true
            }
            p.setDataSource(context, uri)
            surface?.takeIf { it.isValid }?.let(p::setSurface)
            p.prepareAsync()
        } catch (_: Exception) {
            close()
            error = "Preview could not open this file. You can still edit or export subtitles."
        }
    }

    fun poll() {
        if (!ready || !playing) return
        runCatching { player?.currentPosition }.getOrNull()?.let { position = it.toLong() }
    }

    fun seek(to: Long) {
        if (!ready) return
        val target = to.coerceIn(0L, duration)
        runCatching { player?.seekTo(target, MediaPlayer.SEEK_CLOSEST) }
        position = target
    }

    fun toggle() {
        if (!ready) return
        if (playing) pause() else runCatching {
            if (duration > 0L && position >= duration) seek(0L)
            player?.start()
            playing = true
        }
    }

    fun pause() {
        if (!ready || !playing) return
        poll()
        runCatching { player?.pause() }
        playing = false
    }

    fun close() {
        val p = player
        player = null
        ready = false
        playing = false
        runCatching { p?.release() }
    }

    override fun onSurfaceTextureAvailable(texture: SurfaceTexture, width: Int, height: Int) {
        surface?.release()
        surface = Surface(texture).also { output -> runCatching { player?.setSurface(output) } }
    }

    override fun onSurfaceTextureSizeChanged(texture: SurfaceTexture, width: Int, height: Int) = Unit
    override fun onSurfaceTextureUpdated(texture: SurfaceTexture) = Unit
    override fun onSurfaceTextureDestroyed(texture: SurfaceTexture): Boolean {
        runCatching { player?.setSurface(null) }
        surface?.release()
        surface = null
        return true
    }
}
