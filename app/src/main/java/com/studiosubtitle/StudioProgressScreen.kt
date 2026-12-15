package com.studiosubtitle

import android.os.SystemClock
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import java.util.Locale



/** Independent of the selected tab. Only an explicit tap opens job details. */
@Composable
internal fun StudioLiveJobStrip(stage: String, progress: Float?, download: Boolean, onDetails: () -> Unit) {
    val signal = LocalStudioAppearance.current.signal
    val fraction = progress?.takeIf(Float::isFinite)?.coerceIn(0f, 1f)
    Surface(color = StudioRaised, modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(horizontal = 12.dp, vertical = 3.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (download) "MODEL DOWNLOAD" else "ACTIVE JOB", color = signal,
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                    Text(stage.ifBlank { "Preparing…" }, color = StudioInk, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                }
                fraction?.let {
                    Text("${(it * 100).toInt()}%", color = StudioBlue, fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelMedium)
                }
                TextButton(onClick = onDetails) { Text("Job details") }
            }
            if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth(), color = signal, trackColor = StudioPanel)
            else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth(),
                color = signal, trackColor = StudioPanel)
        }
    }
}

/** A local, bounded first-pass preview. Text never enters the shared diagnostic log. */
@Composable
internal fun StudioLiveTranscriptCard(transcript: StudioLiveTranscript) {
    Surface(Modifier.fillMaxWidth(), color = StudioPanel, shape = RoundedCornerShape(14.dp)) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("LIVE JAPANESE", color = StudioBlue, fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelSmall)
            Text(transcript.title, color = StudioInk, maxLines = 1, overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.titleSmall)
            Text(if (transcript.total == 0) "Waiting for the first recognized line…"
                else "${transcript.total} recognized · first-pass preview, before cleanup",
                color = StudioMuted, style = MaterialTheme.typography.bodySmall)
            transcript.recent.asReversed().forEach { cue ->
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(editorTime(cue.startMs), color = StudioBlue, fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall)
                    Text(cue.text, color = StudioInk, maxLines = 4, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

@Composable
fun StudioProgressScreen(
    stage: String,
    progress: Float?,
    onCancel: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    notificationAvailable: Boolean = false,
    startedMs: Long = 0,
    download: Boolean = false,
    extractOnly: Boolean = false,
    translateOnly: Boolean = false,
    modelCopy: Boolean = false,
    details: @Composable () -> Unit = {},
) {
    val signal = LocalStudioAppearance.current.signal
    val workspaceSurface = LocalStudioAppearance.current.raised
    val start = remember(startedMs) { startedMs.takeIf { it > 0 } ?: SystemClock.elapsedRealtime() }
    var elapsed by remember { mutableIntStateOf(0) }
    LaunchedEffect(start) {
        while (true) {
            elapsed = ((SystemClock.elapsedRealtime() - start) / 1000).toInt()
            delay(1000)
        }
    }
    val actual = progress?.takeIf { it.isFinite() }?.coerceIn(0f, 1f)
    val title = if (modelCopy) "Model backup and restore" else if (translateOnly) "English translation" else if (extractOnly) "Extracting audio" else if (download && !stage.startsWith("Verif", true))
        "Downloading models" else studioProgressTitle(stage)
    val steps = when {
        download -> listOf("Transfer", "Verify")
        modelCopy -> listOf("Open files", "Copy & verify")
        translateOnly -> listOf("Load model", "Translate", "Save English")
        extractOnly -> listOf("Media", "Extract")
        else -> listOf("Audio", "Recognize", "Subtitles")
    }
    val current = if (modelCopy) {
        if (stage.startsWith("Saving", true) || stage.startsWith("Restoring", true)) 1 else 0
    } else if (translateOnly) when {
        stage.startsWith("Saving", ignoreCase = true) -> 2
        stage.startsWith("Translating", ignoreCase = true) -> 1
        else -> 0
    } else studioProgressStep(stage, download, extractOnly)
    val shape = RoundedCornerShape(18.dp)
    Column(
        modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Column(
            Modifier.fillMaxWidth().background(
                Brush.verticalGradient(listOf(workspaceSurface, StudioPanel)), shape,
            ).border(1.dp, StudioBlue.copy(alpha = .28f), shape).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(9.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                Box(Modifier.size(7.dp).background(signal, CircleShape))
                Text("STUDIO WORKSPACE", color = StudioBlue, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall)
            }
            Text(title, color = StudioInk, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall)
            Text(if (notificationAvailable) "Check your notifications to track this job." else "Job in progress on this device.", color = StudioMuted,
                style = MaterialTheme.typography.bodySmall)
        }
        Column(Modifier.fillMaxWidth().background(StudioPanel, shape)
            .border(1.dp, StudioStroke, shape).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                steps.forEachIndexed { index, step ->
                    val active = index == current
                    val marker = when {
                        active -> signal
                        index < current && !download -> StudioBlue
                        else -> StudioMuted
                    }
                    val tile = RoundedCornerShape(10.dp)
                    Column(Modifier.weight(1f).heightIn(min = 42.dp)
                        .background(if (active) StudioRaised else StudioBase, tile)
                        .border(1.dp, if (active) signal.copy(alpha = .60f) else StudioStroke, tile)
                        .padding(horizontal = 6.dp, vertical = 5.dp)) {
                        Text("0" + (index + 1), color = marker, fontFamily = FontFamily.Monospace,
                            style = MaterialTheme.typography.labelSmall)
                        Text(step, color = if (active) StudioInk else StudioMuted,
                            style = MaterialTheme.typography.labelSmall, maxLines = 1)
                    }
                }
            }
            Text("Current stage", color = StudioMuted, style = MaterialTheme.typography.labelMedium)
            Text(stage.ifBlank { "Preparing…" }, color = StudioInk, style = MaterialTheme.typography.titleMedium)
            if (actual == null) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth(), color = signal, trackColor = StudioRaised)
            } else {
                LinearProgressIndicator(progress = { actual }, modifier = Modifier.fillMaxWidth(),
                    color = signal, trackColor = StudioRaised)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(if (actual == null) "Working" else "${(actual * 100).toInt()}% of this stage",
                    color = StudioBlue, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                Text("Elapsed " + String.format(Locale.ROOT, "%d:%02d", elapsed / 60, elapsed % 60),
                    color = StudioMuted, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
            }
        }
        details()
        if (onCancel != null) EditorButton("Cancel job", EditorIcon.CLOSE, Modifier.fillMaxWidth(), onClick = onCancel)
    }
}

internal fun studioProgressTitle(stage: String): String {
    val value = stage.lowercase(Locale.ROOT)
    return when {
        "verif" in value || "checksum" in value -> "Verifying files"
        "download" in value -> "Downloading models"
        "translat" in value -> "Translating to English"
        "extract" in value || "decod" in value || "demux" in value -> "Preparing audio"
        "transcrib" in value || "speech" in value || "subtitle" in value || "pass" in value -> "Generating subtitles"
        else -> "Processing media"
    }
}

internal fun studioProgressStep(stage: String, download: Boolean, extractOnly: Boolean): Int {
    val label = stage.lowercase(Locale.ROOT)
    return when {
        download -> if (label.startsWith("verif") || label.endsWith(" is ready")) 1 else 0
        extractOnly -> if ("extract" in label) 1 else 0
        label.startsWith("saving") || label.startsWith("merging") -> 2
        label.startsWith("transcrib") || label.startsWith("aligning") || label.startsWith("translating") || "speech" in label || label.startsWith("loading") || label.startsWith("pass ") -> 1
        else -> 0
    }
}
