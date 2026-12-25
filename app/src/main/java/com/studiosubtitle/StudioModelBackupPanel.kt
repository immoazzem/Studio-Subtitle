package com.studiosubtitle

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import java.util.Locale

/** One installed, verified file. Multiple files can belong to the same model. */
internal data class StudioBackupAsset(val key: String, val label: String, val fileName: String, val bytes: Long)

@Composable
internal fun StudioModelBackupPanel(
    installed: List<StudioBackupAsset>,
    enabled: Boolean,
    onRestore: () -> Unit,
    onBackup: (StudioBackupAsset) -> Unit,
    onBackupAll: () -> Unit,
    modifier: Modifier = Modifier,
) {
    OutlinedCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("MODEL BACKUP", color = StudioBlue, fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.labelSmall)
            Text("Keep a copy of your models", style = MaterialTheme.typography.titleMedium)
            Text("Choose a folder outside Studio, such as a Studio Models subfolder in Downloads. You can also copy the backups to your PC.",
                color = StudioMuted, style = MaterialTheme.typography.bodySmall)
            Text("Wait for “Model backup saved” before uninstalling. Studio reopens the saved file to check it. This backs up models, not projects, subtitles, or audio.",
                color = StudioMuted, style = MaterialTheme.typography.bodySmall)
            if (!enabled) {
                Text("Backup and restore are available when the current job finishes.",
                    color = StudioMuted, style = MaterialTheme.typography.bodySmall)
            }
            EditorButton("Restore model files", modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                enabled = enabled, primary = installed.isEmpty(), onClick = onRestore)
            Text("Select one or more saved files. Studio verifies each file before installing it.",
                color = StudioMuted, style = MaterialTheme.typography.bodySmall)
            HorizontalDivider()
            if (installed.isEmpty()) {
                Text("No supported models installed. Download a model or restore a backup to get started.",
                    color = StudioMuted, style = MaterialTheme.typography.bodySmall)
            } else {
                if (installed.size > 1) {
                    EditorButton("Save all model backups", modifier = Modifier.fillMaxWidth().heightIn(min = 46.dp),
                        enabled = enabled, onClick = onBackupAll)
                    Text(backupSize(installed.sumOf { it.bytes }) + " across ${installed.size} files",
                        color = StudioMuted, style = MaterialTheme.typography.bodySmall)
                }
                Text("INSTALLED MODEL FILES", color = StudioBlue, fontFamily = FontFamily.Monospace,
                    style = MaterialTheme.typography.labelSmall)
                installed.forEachIndexed { index, asset ->
                    if (index > 0) HorizontalDivider()
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(asset.label, style = MaterialTheme.typography.bodyMedium)
                            Text(asset.fileName, color = StudioMuted, style = MaterialTheme.typography.bodySmall)
                            Text(backupSize(asset.bytes), color = StudioMuted, style = MaterialTheme.typography.labelSmall)
                        }
                        EditorButton("Save backup", modifier = Modifier.heightIn(min = 44.dp), enabled = enabled,
                            onClick = { onBackup(asset) })
                    }
                }
            }
        }
    }
}

private fun backupSize(bytes: Long): String = when {
    bytes >= 1_000_000_000L -> String.format(Locale.getDefault(), "About %.2f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000L -> String.format(Locale.getDefault(), "About %.2f MB", bytes / 1_000_000.0)
    bytes >= 1_000L -> String.format(Locale.getDefault(), "About %.1f kB", bytes / 1_000.0)
    else -> "$bytes B"
}
