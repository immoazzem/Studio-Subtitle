package com.studiosubtitle

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.util.Locale

@Composable
internal fun StudioExportWorkspace(
    project: StudioProject?,
    projects: List<StudioProject>,
    cues: List<Cue>,
    hasRaw: Boolean,
    hasAudio: Boolean,
    enabled: Boolean,
    onChoose: (StudioProject) -> Unit,
    onGoStudio: () -> Unit,
    onSave: (StudioEditorExport) -> Unit,
    onShare: (StudioEditorExport) -> Unit,
    onRaw: () -> Unit,
    onWav: () -> Unit,
    onClean: () -> Unit,
    onBackupProject: () -> Unit,
    canBackUpEnglish: Boolean = true,
    onRestoreProject: () -> Unit,
    translationActions: (@Composable () -> Unit)? = null,
) {
    val context = LocalContext.current
    var selected by rememberSaveable(project?.id) { mutableStateOf(StudioSidecar.SRT.name) }
    val format = StudioSidecar.valueOf(selected)
    val file by produceState<StudioEditorExport?>(null, project, cues, format) {
        value = null
        if (project != null && cues.any { it.text.isNotBlank() }) {
            value = withContext(Dispatchers.IO) {
                val identity = MessageDigest.getInstance("SHA-256").digest(project.id.toByteArray())
                    .joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 255) }
                val saved = EditorDesignPrefs(context.applicationContext, identity)
                studioSidecar(format, cues, saved.style(), saved.x(), saved.y(),
                    if (project.mode.video) studioExportAspect(context, Uri.parse(project.uri)) else 3f)
            }
        }
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)) {
        ExportPanel("PROJECT BACKUP", "Keep the original Japanese, edited captions and saved English together. Media, models and styling are not included.") {
            OutlinedButton(onClick = onBackupProject, enabled = enabled && canBackUpEnglish && project != null && cues.isNotEmpty(),
                modifier = Modifier.fillMaxWidth()) { Text("Save project backup") }
            if (!canBackUpEnglish) Text("Backup paused so the saved English is not left out.",
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            OutlinedButton(onClick = onRestoreProject, enabled = enabled,
                modifier = Modifier.fillMaxWidth()) { Text("Restore project backup") }
            Text("Restore creates a new subtitle project without changing existing projects.",color=StudioMuted,
                style=MaterialTheme.typography.bodySmall)
        }
        ExportPanel("EXPORT & DELIVERY", if (project == null) "Choose a local project to export."
            else "Keep captions and recovered audio as separate files.") {
            if (project == null) {
                if (projects.isEmpty()) {
                    Text("No projects to export yet.", color = StudioMuted, style = MaterialTheme.typography.bodySmall)
                    Button(onClick = onGoStudio) { Text("Open Studio") }
                } else projects.forEach { p ->
                    OutlinedButton(onClick = { onChoose(p) }, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
                        Text(p.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            } else {
                Text(project.title, color = StudioInk, style = MaterialTheme.typography.titleMedium, maxLines = 2,
                    overflow = TextOverflow.Ellipsis)
                Text(if (cues.isEmpty()) "No final captions yet" else cues.size.toString() + " editable cues",
                    color = StudioMuted, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                if (projects.size > 1) {
                    var picker by remember { mutableStateOf(false) }
                    Box {
                        TextButton(onClick = { picker = true }, enabled = enabled) { Text("Choose another project") }
                        DropdownMenu(expanded = picker, onDismissRequest = { picker = false },
                            modifier = Modifier.heightIn(max = 380.dp)) {
                            projects.forEach { p -> DropdownMenuItem(text = { Text(p.title, maxLines = 1,
                                overflow = TextOverflow.Ellipsis) }, onClick = { picker = false; onChoose(p) }) }
                        }
                    }
                }
            }
        }
        if (project != null) {
            ExportPanel("01 // EDITED SUBTITLES", "Text and cue timing export, using the current transcript.") {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    StudioSidecar.entries.forEach { item ->
                        EditorButton(item.name, modifier = Modifier.weight(1f).height(43.dp), selected = format == item,
                            onClick = { selected = item.name })
                    }
                }
                val prepared = file?.takeIf { it.extension == format.extension }
                Text(when (format) {
                    StudioSidecar.SRT -> "SubRip · broad player compatibility"
                    StudioSidecar.VTT -> "WebVTT · browser players"
                    StudioSidecar.ASS -> "ASS · style and position in compatible players"
                }, color = StudioMuted, style = MaterialTheme.typography.bodySmall)
                prepared?.let {
                    Text(String.format(Locale.ROOT, "%.1f KiB", it.body.toByteArray(Charsets.UTF_8).size / 1024.0),
                        color = StudioBlue, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    EditorButton("Save file", EditorIcon.EXPORT, Modifier.weight(1f).height(46.dp),
                        enabled = enabled && prepared != null, primary = true, onClick = { prepared?.let(onSave) })
                    EditorButton("Share", modifier = Modifier.weight(1f).height(46.dp),
                        enabled = enabled && prepared != null, onClick = { prepared?.let(onShare) })
                }
                if (cues.isEmpty()) Text("Transcribe or add cues in Studio to export edited subtitles.",
                    color = StudioMuted, style = MaterialTheme.typography.bodySmall)
            }
            if (translationActions != null) ExportPanel("TRANSLATION", "Keep Japanese and optional English together in this project.") {
                translationActions()
            }
            ExportPanel("02 // SOURCE OUTPUTS", "Keep the first-pass transcript or a reusable local audio copy.") {
                EditorButton("Save Raw Japanese SRT", EditorIcon.EXPORT, Modifier.fillMaxWidth().heightIn(min = 43.dp),
                    enabled = enabled && hasRaw, onClick = onRaw)
                Text(if (project.mode.subtitleOnly && hasRaw) "Original imported SRT, before any edits; encoding and numbering are unchanged."
                    else if (project.mode.subtitleOnly) "Reopen the original SRT to keep a byte-for-byte copy."
                    else if (hasRaw) "Recognizer pass 1, before cleanup, merging, or edits."
                    else "Transcribe on a current build to capture raw Japanese.", color = StudioMuted,
                    style = MaterialTheme.typography.bodySmall)
                EditorButton("Save Cleaned Japanese SRT", EditorIcon.EXPORT, Modifier.fillMaxWidth().heightIn(min = 43.dp),
                    enabled = enabled && hasRaw, onClick = onClean)
                Text("Applies the offline WhisperJAV Balanced cleanup to the raw track. Keeps the source and your edits.",
                    color = StudioMuted, style = MaterialTheme.typography.bodySmall)
                EditorButton("Save recovered WAV", EditorIcon.EXPORT, Modifier.fillMaxWidth().heightIn(min = 43.dp),
                    enabled = enabled && hasAudio, onClick = onWav)
                if (!hasAudio) Text("Extract audio first to enable WAV export.", color = StudioMuted,
                    style = MaterialTheme.typography.bodySmall)
            }
            ExportPanel("OUTPUT SUPPORT", "This Android build exports subtitle sidecars and recovered WAV. Video burn-in is not available.") {}
        }
    }
}

@Composable
private fun ExportPanel(title: String, description: String, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp),
        border = BorderStroke(1.dp, StudioStroke), colors = CardDefaults.outlinedCardColors(containerColor = StudioPanel)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, color = StudioBlue, fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold,
                style = MaterialTheme.typography.labelMedium)
            Text(description, color = StudioMuted, style = MaterialTheme.typography.bodyMedium)
            content()
        }
    }
}

private fun studioExportAspect(context: Context, uri: Uri): Float {
    val reader = MediaMetadataRetriever()
    return try {
        reader.setDataSource(context, uri)
        val width = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toFloatOrNull()
        val height = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toFloatOrNull()
        val rotation = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull()
        if (width != null && height != null && width > 0f && height > 0f)
            if (rotation == 90 || rotation == 270) height / width else width / height
        else 9f / 16f
    } catch (_: Exception) { 9f / 16f }
    finally { runCatching { reader.release() } }
}
