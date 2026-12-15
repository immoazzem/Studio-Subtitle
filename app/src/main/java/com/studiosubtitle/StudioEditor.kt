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
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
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
import kotlin.math.abs
import kotlin.math.roundToLong

@Composable
fun StudioEditor(
    source: Uri,
    isVideo: Boolean,
    wav: File?,
    cues: List<Cue>,
    onCuesChanged: (List<Cue>) -> Unit,
    onExportFormat: ((StudioEditorExport) -> Unit)? = null,
    projectKey: String? = null,
    onExport: () -> Unit,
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
    var editing by remember(source) { mutableStateOf<Int?>(null) }
    var draft by remember(source) { mutableStateOf<Cue?>(null) }
    var selected by remember(source) { mutableStateOf<Int?>(null) }
    var waveform by remember(source, wav) { mutableStateOf<FloatArray?>(null) }
    var dragPosition by remember(source) { mutableStateOf<Float?>(null) }
    val duration = maxOf(playback.duration, cues.maxOfOrNull { it.endMs } ?: 0L)
    val canSeek = playback.ready && playback.duration > 0L
    val at = dragPosition?.roundToLong() ?: playback.position
    val caption = cues.firstOrNull { at >= it.startMs && at < it.endMs }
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

    fun update(next: List<Cue>) {
        if (next == cues) return
        if (undo.size >= 30) undo.removeAt(0)
        undo.add(cues.toList())
        redo.clear()
        onCuesChanged(next)
    }

    LazyColumn(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item {
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                StudioEditorCanvas(
                    ratio = ratio, ratioText = ratioText,
                    caption = caption?.text ?: cues.getOrNull(selected ?: -1)?.text?.takeIf { tab != "Script" },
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
                )
                playback.error?.let { error ->
                    Text(error, color = MaterialTheme.colorScheme.error)
                }
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(onClick = { playback.toggle() }, enabled = playback.ready) {
                        Text(if (playback.playing) "Pause" else "Play")
                    }
                    Text(
                        "${editorTime(at)} / ${editorTime(duration)}",
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Button(onClick = { exporting = true }, enabled = cues.any { it.text.isNotBlank() }) { Text("Export") }
                }
                if (duration > 0L) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("Timeline", style = MaterialTheme.typography.labelLarge)
                        FilterChip(selected = zoom, onClick = { zoomCenter = at; zoom = !zoom },
                            label = { Text(if (zoom) "2×" else "1×") })
                    }
                    val span = if (zoom) (duration / 2).coerceAtLeast(1) else duration
                    val windowStart = if (zoom) (zoomCenter - span / 2).coerceIn(0, duration - span) else 0L
                    StudioWaveform(
                        waveform, cues, duration, windowStart, span, at, canSeek,
                        seek = { playback.seek(it) }, preview = { dragPosition = it.toFloat() },
                        endScrub = { dragPosition?.let { playback.seek(it.roundToLong()) }; dragPosition = null },
                        cancelScrub = { dragPosition = null },
                    )
                    Slider(
                        value = at.toFloat().coerceIn(0f, duration.toFloat()),
                        onValueChange = { dragPosition = it },
                        onValueChangeFinished = {
                            dragPosition?.let {
                                playback.seek(it.roundToLong())
                                if (zoom) zoomCenter = it.roundToLong()
                            }
                            dragPosition = null
                        },
                        modifier = Modifier.semantics { contentDescription = "Seek in media" },
                        enabled = canSeek,
                        valueRange = 0f..duration.toFloat(),
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                    listOf("Script", "Style", "Animate").forEach { name ->
                        FilterChip(selected = tab == name, onClick = {
                            if (name != "Script" && selected == null && cues.isNotEmpty()) selected = 0
                            tab = name
                        }, label = { Text(name) })
                    }
                }
                if (tab == "Script") Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(
                        enabled = undo.isNotEmpty(),
                        onClick = {
                            redo.add(cues.toList())
                            onCuesChanged(undo.removeAt(undo.lastIndex))
                            selected = null
                        },
                    ) { Text("Undo") }
                    TextButton(
                        enabled = redo.isNotEmpty(),
                        onClick = {
                            undo.add(cues.toList())
                            onCuesChanged(redo.removeAt(redo.lastIndex))
                            selected = null
                        },
                    ) { Text("Redo") }
                    TextButton(
                        enabled = duration > 0,
                        onClick = {
                            val start = at.coerceIn(0L, duration - 1)
                            draft = Cue(start, minOf(start + 2000, duration), "")
                        },
                    ) { Text("Add cue") }
                }
                if (tab == "Script" && cues.isEmpty()) Text("No captions yet. You can add one manually.")
            }
        }
        if (tab == "Style") item { StudioStylePanel(style) { style = it } }
        if (tab == "Animate") item {
            StudioAnimatePanel(highlighted, accent, pop, { highlighted = it }, { accent = it }, { pop = it })
        }
        if (tab == "Script") itemsIndexed(cues) { index, cue ->
            val active = index == selected || cue == caption
            Card(
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp),
                colors = CardDefaults.cardColors(
                    containerColor = if (active) MaterialTheme.colorScheme.secondaryContainer
                    else MaterialTheme.colorScheme.surfaceVariant,
                ),
            ) {
                Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp)) {
                    Text(
                        "${index + 1}   ${editorTime(cue.startMs)} → ${editorTime(cue.endMs)}",
                        style = MaterialTheme.typography.labelMedium,
                        fontFamily = FontFamily.Monospace,
                    )
                    TextButton(
                        onClick = { selected = index; editing = index },
                    ) {
                        Text(cue.text.ifBlank { "(Empty cue)" }, Modifier.fillMaxWidth())
                    }
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(enabled = canSeek, onClick = {
                            selected = index
                            playback.seek(cue.startMs)
                            if (zoom) zoomCenter = cue.startMs
                        }) { Text("Seek") }
                        TextButton(onClick = { selected = index; editing = index }) { Text("Edit") }
                        TextButton(
                            enabled = studioSplitCue(cue, at) != null,
                            onClick = {
                                val parts = studioSplitCue(cue, at)
                                if (parts != null) update(cues.take(index) + parts + cues.drop(index + 1))
                            },
                        ) { Text("Split") }
                        TextButton(
                            enabled = index < cues.lastIndex,
                            onClick = {
                                val next = cues[index + 1]
                                val merged = Cue(
                                    minOf(cue.startMs, next.startMs), maxOf(cue.endMs, next.endMs),
                                    listOf(cue.text, next.text).filter { it.isNotBlank() }.joinToString("\n"),
                                )
                                update(cues.take(index) + merged + cues.drop(index + 2))
                            },
                        ) { Text("Merge") }
                    }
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
    if (exporting) StudioExportSheet(onClose = { exporting = false }, formats = onExportFormat != null) { kind ->
        exporting = false
        if (onExportFormat == null) onExport()
        else onExportFormat(studioSidecar(kind, cues, style, captionX, captionY, if (isVideo) ratio else 16f / 9f))
    }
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
    editing?.let { index ->
        val cue = cues.getOrNull(index)
        if (cue != null) {
            CueEditDialog(
                cue = cue,
                onDismiss = { editing = null },
                onDelete = {
                    update(cues.filterIndexed { i, _ -> index != i })
                    selected = null
                    editing = null
                },
                onApply = { changed ->
                    val next = cues.mapIndexed { i, old -> if (i == index) changed else old }
                        .sortedBy { it.startMs }
                    selected = next.indexOf(changed)
                    update(next)
                    editing = null
                },
            )
        } else {
            LaunchedEffect(index) { editing = null }
        }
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
private fun StudioExportSheet(onClose: () -> Unit, formats: Boolean, export: (StudioSidecar) -> Unit) {
    var selected by remember { mutableStateOf(StudioSidecar.SRT) }
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Export & delivery", style = MaterialTheme.typography.titleLarge)
            Text("Sidecar subtitles", style = MaterialTheme.typography.titleMedium)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                StudioSidecar.entries.filter { formats || it == StudioSidecar.SRT }.forEach { kind ->
                    FilterChip(selected = kind == selected, onClick = { selected = kind },
                        label = { Text(kind.name) })
                }
            }
            Text(when (selected) {
                StudioSidecar.SRT -> "Plain text and timing for most players."
                StudioSidecar.VTT -> "Plain text and timing for web players."
                StudioSidecar.ASS -> "Includes caption position and basic style. Playback support varies by player."
            }, style = MaterialTheme.typography.bodySmall)
            Text("Burned-in video, 4K and 60 fps rendering are not available.",
                style = MaterialTheme.typography.bodySmall)
            Button(onClick = { export(selected) }, modifier = Modifier.fillMaxWidth()) { Text("Save ${selected.name}") }
        }
    }
}

@Composable
private fun StudioWaveform(
    samples: FloatArray?, cues: List<Cue>, duration: Long, windowStart: Long, span: Long,
    position: Long, canSeek: Boolean, seek: (Long) -> Unit, preview: (Long) -> Unit,
    endScrub: () -> Unit, cancelScrub: () -> Unit,
) {
    val foreground = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    val marker = MaterialTheme.colorScheme.onSurface
    val seekNow by rememberUpdatedState(seek)
    val previewNow by rememberUpdatedState(preview)
    val finishNow by rememberUpdatedState(endScrub)
    val cancelNow by rememberUpdatedState(cancelScrub)
    Canvas(
        Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(8.dp))
            .background(track)
            .semantics { contentDescription = if (samples == null) "Subtitle timeline" else "Audio waveform and subtitle timeline" }
            .pointerInput(canSeek, windowStart, span) {
                if (canSeek) detectTapGestures { p ->
                    seekNow(windowStart + (span * (p.x / size.width).coerceIn(0f, 1f)).roundToLong())
                }
            }
            .pointerInput(canSeek, windowStart, span) {
                if (canSeek) detectHorizontalDragGestures(
                    onDragEnd = { finishNow() }, onDragCancel = { cancelNow() },
                ) { change, _ ->
                    change.consume()
                    previewNow(windowStart + (span * (change.position.x / size.width).coerceIn(0f, 1f)).roundToLong())
                }
            },
    ) {
        if (duration <= 0 || span <= 0) return@Canvas
        val center = size.height * .38f
        samples?.let { values ->
            val slots = 96
            val step = size.width / slots
            for (i in 0 until slots) {
                val time = windowStart + span * (i + .5f) / slots
                val index = (time * values.size / duration).toInt().coerceIn(0, values.lastIndex)
                val height = (size.height * .32f * values[index]).coerceAtLeast(1f)
                val px = (i + .5f) * step
                drawLine(foreground.copy(alpha = .7f), Offset(px, center - height),
                    Offset(px, center + height), strokeWidth = (step * .65f).coerceAtLeast(1f))
            }
        }
        for (cue in cues) {
            if (cue.endMs <= windowStart || cue.startMs >= windowStart + span) continue
            val start = size.width * (cue.startMs - windowStart).coerceIn(0L, span).toFloat() / span
            val end = size.width * (cue.endMs - windowStart).coerceIn(0L, span).toFloat() / span
            if (end > start) drawRect(foreground, Offset(start, size.height * .77f),
                Size(end - start, size.height * .13f))
        }
        if (position in windowStart..(windowStart + span)) {
            val playhead = size.width * (position - windowStart).toFloat() / span
            drawLine(marker, Offset(playhead, 0f), Offset(playhead, size.height), strokeWidth = 2.dp.toPx())
        }
    }
}

private class EditorDesignPrefs(context: Context, private val id: String) {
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
