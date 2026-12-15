/*
 * Studio Subtitle: a native editor, informed by the supplied Android UX prototype.
 * Playback, waveform and cue timings come from the selected media/job.
 */
package com.studiosubtitle

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.Uri
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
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
import kotlin.math.abs
import kotlin.math.roundToLong

@Composable
fun StudioEditor(
    source: Uri,
    isVideo: Boolean,
    wav: File?,
    cues: List<Cue>,
    onCuesChanged: (List<Cue>) -> Unit,
    onExport: () -> Unit,
) {
    val context = LocalContext.current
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
                Text("Script & timing", style = MaterialTheme.typography.titleLarge)
                if (isVideo) {
                    BoxWithConstraints(
                        Modifier.fillMaxWidth().height(196.dp)
                            .clip(RoundedCornerShape(14.dp)).background(Color.Black),
                        contentAlignment = Alignment.Center,
                    ) {
                        val ratio = playback.aspectRatio ?: (16f / 9f)
                        val videoWidth = minOf(maxWidth, maxHeight * ratio)
                        val videoHeight = minOf(maxHeight, videoWidth / ratio)
                        AndroidView(
                            factory = { SurfaceView(it).also { view -> view.holder.addCallback(playback) } },
                            modifier = Modifier.size(videoWidth, videoHeight),
                        )
                        if (caption != null) {
                            Text(
                                caption.text,
                                color = Color.White,
                                modifier = Modifier.align(Alignment.BottomCenter).padding(10.dp)
                                    .background(Color.Black.copy(alpha = 0.8f), RoundedCornerShape(6.dp))
                                    .padding(horizontal = 9.dp, vertical = 4.dp),
                            )
                        }
                    }
                } else if (caption != null) {
                    Text(caption.text, style = MaterialTheme.typography.titleMedium)
                }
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
                    Button(onClick = onExport, enabled = cues.isNotEmpty()) { Text("Export SRT") }
                }
                if (duration > 0L) {
                    StudioWaveform(
                        waveform, cues, duration, at, canSeek,
                        seek = { playback.seek(it) },
                    )
                    Slider(
                        value = at.toFloat().coerceIn(0f, duration.toFloat()),
                        onValueChange = { dragPosition = it },
                        onValueChangeFinished = {
                            dragPosition?.let { playback.seek(it.roundToLong()) }
                            dragPosition = null
                        },
                        modifier = Modifier.semantics { contentDescription = "Seek in media" },
                        enabled = canSeek,
                        valueRange = 0f..duration.toFloat(),
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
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
                if (cues.isEmpty()) Text("No captions yet. You can add one manually.")
            }
        }
        itemsIndexed(cues) { index, cue ->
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
                    Text(cue.text.ifBlank { "(Empty cue)" }, Modifier.padding(top = 6.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        TextButton(enabled = canSeek, onClick = {
                            selected = index
                            playback.seek(cue.startMs)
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

@Composable
private fun StudioWaveform(
    samples: FloatArray?,
    cues: List<Cue>,
    duration: Long,
    position: Long,
    canSeek: Boolean,
    seek: (Long) -> Unit,
) {
    val foreground = MaterialTheme.colorScheme.primary
    val track = MaterialTheme.colorScheme.surfaceVariant
    val marker = MaterialTheme.colorScheme.onSurface
    Canvas(
        Modifier.fillMaxWidth().height(48.dp).clip(RoundedCornerShape(8.dp))
            .background(track)
            .semantics { contentDescription = if (samples == null) "Subtitle timeline" else "Audio waveform and subtitle timeline" }
            .pointerInput(canSeek, duration) {
                if (canSeek) detectTapGestures { p ->
                    val fraction = (p.x / size.width).coerceIn(0f, 1f)
                    seek((duration * fraction).roundToLong())
                }
            },
    ) {
        if (duration <= 0) return@Canvas
        val center = size.height * 0.4f
        samples?.let { values ->
            val width = size.width / values.size
            for (i in values.indices) {
                val height = (size.height * 0.32f * values[i]).coerceAtLeast(1f)
                val x = (i + 0.5f) * width
                drawLine(foreground.copy(alpha = 0.7f), Offset(x, center - height),
                    Offset(x, center + height), strokeWidth = (width * 0.65f).coerceAtLeast(1f))
            }
        }
        for (cue in cues) {
            val start = size.width * cue.startMs.toFloat() / duration
            val end = size.width * cue.endMs.toFloat() / duration
            if (end > start) drawRect(foreground, Offset(start, size.height * 0.8f),
                Size(end - start, size.height * 0.12f))
        }
        val playhead = size.width * position.coerceIn(0L, duration).toFloat() / duration
        drawLine(marker, Offset(playhead, 0f), Offset(playhead, size.height), strokeWidth = 2.dp.toPx())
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

private class StudioPlayback : SurfaceHolder.Callback {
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
    private var holder: SurfaceHolder? = null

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
            holder?.takeIf { it.surface?.isValid == true }?.let(p::setDisplay)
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

    override fun surfaceCreated(surface: SurfaceHolder) {
        holder = surface
        runCatching { player?.setDisplay(surface) }
    }
    override fun surfaceChanged(surface: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(surface: SurfaceHolder) {
        if (holder === surface) {
            holder = null
            runCatching { player?.setDisplay(null) }
        }
    }
}
