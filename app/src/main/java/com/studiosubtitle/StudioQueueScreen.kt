package com.studiosubtitle

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date

@Composable
internal fun StudioQueueScreen(
    entries: List<StudioQueueEntry>,
    processing: Boolean,
    jobControl: StudioJobControl,
    pauseAfterFile: Boolean,
    onAdd: (StudioQueueMode) -> Unit,
    onStart: () -> Unit,
    onPause: () -> Unit,
    onPauseAfterFile: () -> Unit,
    onRetry: (String) -> Unit,
    onRemove: (String) -> Unit,
    onOpenCompleted: (String) -> Unit,
    modifier: Modifier = Modifier,
    busyElsewhere: Boolean = false,
    stage: String = "",
    progress: Float? = null,
    jobInfo: String? = null,
    jobError: String? = null,
    onCancelCurrent: (() -> Unit)? = null,
    details: @Composable () -> Unit = {},
) {
    var pendingRemoval by remember { mutableStateOf<StudioQueueEntry?>(null) }
    LazyColumn(modifier.fillMaxSize(), contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp)) {
        item("hero") {
            val shape = RoundedCornerShape(23.dp)
            Column(Modifier.fillMaxWidth().background(Brush.linearGradient(
                listOf(StudioRaised, StudioPanel)), shape).padding(17.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("BATCH WORKSPACE", color = StudioBlue, style = MaterialTheme.typography.labelSmall,
                    fontFamily = FontFamily.Monospace)
                Text("Queue", color = Color.White, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.Bold)
                val ready = entries.count { it.status == StudioQueueStatus.QUEUED }
                val done = entries.count { it.status == StudioQueueStatus.COMPLETE }
                Text("$ready ready   ·   $done complete", color = Color(0xFFD4DDF3), style = MaterialTheme.typography.bodyMedium)
                Text(if (jobControl == StudioJobControl.PAUSING) "Pausing at a checkpoint…"
                    else if (jobControl == StudioJobControl.PAUSED) "Batch paused"
                    else if (jobControl == StudioJobControl.STOPPING) "Stopping batch…"
                    else if (pauseAfterFile) "Pausing after the current file…"
                    else if (processing) "Processing one file at a time"
                    else "Add files to process in order, one at a time.", color = Color(0xFFB7C5E0),
                    style = MaterialTheme.typography.bodySmall)
                if (processing) {
                    OutlinedButton(onClick = onPause, enabled = jobControl in setOf(StudioJobControl.RUNNING, StudioJobControl.PAUSING, StudioJobControl.PAUSED)) {
                        Text(if (jobControl == StudioJobControl.RUNNING) "Pause" else "Resume")
                    }
                    if (jobControl == StudioJobControl.RUNNING) TextButton(onClick = onPauseAfterFile) {
                        Text(if (pauseAfterFile) "Keep queue running" else "Pause after this file")
                    }
                    if (onCancelCurrent != null) TextButton(onClick = onCancelCurrent) { Text("Stop batch") }
                } else Button(onClick = onStart, enabled = ready > 0 && !busyElsewhere) { Text("Run queue") }
            }
        }
        if (processing || jobInfo != null || jobError != null) item("status") {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (processing) {
                        Text(stage.ifBlank { "Preparing queue" }, style = MaterialTheme.typography.titleSmall)
                        if (progress == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                        else {
                            LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
                            Text("${(progress * 100).toInt()}% of this stage", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    jobInfo?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                    jobError?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
                }
            }
        }
        item("import") {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                OutlinedButton(onClick = { onAdd(StudioQueueMode.VIDEO) }, modifier = Modifier.weight(1f)) { Text("+ Videos") }
                OutlinedButton(onClick = { onAdd(StudioQueueMode.AUDIO) }, modifier = Modifier.weight(1f)) { Text("+ Audio") }
            }
        }
        if (entries.isEmpty()) item("empty") {
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("No files in the queue", style = MaterialTheme.typography.titleMedium)
                    Text("Choose videos or audio from your phone. Files stay local and are not processed until you run the queue.",
                        style = MaterialTheme.typography.bodySmall)
                }
            }
        }
        items(entries, key = { it.id }) { entry ->
            val badge = when (entry.status) {
                StudioQueueStatus.QUEUED -> "Queued" to MaterialTheme.colorScheme.onSurfaceVariant
                StudioQueueStatus.RUNNING -> "Processing" to MaterialTheme.colorScheme.primary
                StudioQueueStatus.COMPLETE -> "Complete" to Color(0xFF7DE1B5)
                StudioQueueStatus.FAILED -> "Failed" to MaterialTheme.colorScheme.error
                StudioQueueStatus.INTERRUPTED -> "Interrupted" to Color(0xFFFFCD83)
            }
            val updated = remember(entry.updatedAt) { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(entry.updatedAt)) }
            OutlinedCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text(entry.title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(badge.first, color = badge.second, style = MaterialTheme.typography.labelMedium)
                    }
                    Text(entry.mode.display, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.labelSmall)
                    Text(updated + if (entry.attempts > 0) "  ·  Attempt ${entry.attempts}" else "",
                        color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
                    entry.error?.let { Text(it, color = badge.second, style = MaterialTheme.typography.bodySmall) }
                    when (entry.status) {
                        StudioQueueStatus.QUEUED -> TextButton(onClick = { pendingRemoval = entry }) { Text("Remove from queue") }
                        StudioQueueStatus.FAILED, StudioQueueStatus.INTERRUPTED ->
                            TextButton(onClick = { onRetry(entry.id) }) { Text("Retry") }
                        StudioQueueStatus.COMPLETE -> entry.projectId?.let { id ->
                            TextButton(onClick = { onOpenCompleted(id) }) { Text("Open subtitles") }
                        }
                        StudioQueueStatus.RUNNING -> Unit
                    }
                }
            }
        }
        item("detail") { details() }
    }
    pendingRemoval?.let { entry ->
        AlertDialog(onDismissRequest = { pendingRemoval = null }, title = { Text("Remove from queue?") },
            text = { Text("The original file won’t be deleted.") },
            confirmButton = { TextButton(onClick = { pendingRemoval = null; onRemove(entry.id) }) { Text("Remove") } },
            dismissButton = { TextButton(onClick = { pendingRemoval = null }) { Text("Keep") } })
    }
}
