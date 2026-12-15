package com.studiosubtitle

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.util.Locale

private fun consoleTime(ms: Long): String = String.format(Locale.ROOT, "%02d:%02d", ms / 60000, ms / 1000 % 60)

@Composable
internal fun StudioJobConsole(entries: List<StudioJobEvent>, all: Boolean = false) {
    if (entries.isEmpty()) return
    val context = LocalContext.current
    val shape = RoundedCornerShape(16.dp)
    Column(Modifier.fillMaxWidth().background(StudioPanel, shape).border(1.dp, StudioStroke, shape).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("PIPELINE CONSOLE · " + entries.size, Modifier.weight(1f), color = StudioBlue,
                fontFamily = FontFamily.Monospace, fontWeight = FontWeight.SemiBold, style = MaterialTheme.typography.labelMedium)
            TextButton(onClick = {
                val text = entries.joinToString("\n") { "[" + consoleTime(it.elapsedMs) + "] " + it.label }
                context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("Studio job stages", text))
            }) { Text("Copy") }
        }
        Column(Modifier.fillMaxWidth().background(StudioBase, RoundedCornerShape(10.dp)).padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp)) {
            (if (all) entries else entries.takeLast(6)).forEachIndexed { index, event ->
                val isLatest = index == (if (all) entries.size else minOf(entries.size, 6)) - 1
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(consoleTime(event.elapsedMs), color = StudioBlue, fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.labelSmall)
                    Text(event.label, color = if (isLatest) StudioInk else StudioMuted,
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}
