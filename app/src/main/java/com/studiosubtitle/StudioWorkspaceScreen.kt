package com.studiosubtitle

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

@Composable
fun StudioWorkspaceScreen(
    projects: List<StudioProject>,
    onImport: (StudioMode) -> Unit,
    onOpen: (StudioProject) -> Unit,
    onSettings: () -> Unit,
    modifier: Modifier = Modifier,
    canChangeProject: Boolean = true,
    liveTranscript: StudioLiveTranscript? = null,
    feedback: (@Composable () -> Unit)? = null,
) {
    val recent = projects.maxByOrNull { it.opened }
    val border = StudioStroke
    val accent = StudioBlue
    val surface = StudioPanel
    val dark = StudioVoid
    val raised = StudioRaised
    val shape = RoundedCornerShape(15.dp)
    LazyColumn(
        modifier.fillMaxWidth().background(StudioBase),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 8.dp, bottom = 20.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        if (feedback != null) item("workspace-feedback") { feedback() }
        if (liveTranscript != null) item("live-japanese") { StudioLiveTranscriptCard(liveTranscript) }
        item {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("THE STUDIO", color = accent, fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                    Text("Workspace", color = StudioInk, fontWeight = FontWeight.Bold, style = MaterialTheme.typography.headlineSmall)
                }
                EditorIconButton("Workspace settings", EditorIcon.MORE, click = onSettings)
            }
            Column(Modifier.fillMaxWidth().clip(shape).border(1.dp, border, shape).background(surface)) {
                Box(
                    Modifier.fillMaxWidth().height(234.dp)
                        .background(Brush.radialGradient(listOf(raised, dark))),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxWidth().height(218.dp).padding(horizontal = 16.dp, vertical = 7.dp)) {
                        val frameH = size.height
                        val frameW = minOf(size.width, frameH * 9f / 16f)
                        val left = (size.width - frameW) / 2
                        val radius = CornerRadius(12.dp.toPx())
                        drawRoundRect(dark, Offset(left, 0f), Size(frameW, frameH), radius)
                        drawRoundRect(border, Offset(left, 0f), Size(frameW, frameH), radius, style = Stroke(1.dp.toPx()))
                        val inset = 11.dp.toPx()
                        drawRoundRect(accent.copy(alpha = .48f), Offset(left + inset, inset),
                            Size((frameW - 2 * inset).coerceAtLeast(1f), (frameH - 2 * inset).coerceAtLeast(1f)),
                            CornerRadius(5.dp.toPx()),
                            style = Stroke(1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(5.dp.toPx(), 4.dp.toPx()))))
                    }
                    Text("LOCAL PROJECT", modifier = Modifier.align(Alignment.TopStart).padding(10.dp),
                        color = StudioMuted, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace)
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        EditorGlyph(EditorIcon.FRAME, accent, Modifier.size(26.dp))
                        Text("Preview", color = StudioInk, fontWeight = FontWeight.SemiBold)
                        Text("Opens in editor", color = StudioMuted, style = MaterialTheme.typography.labelSmall)
                    }
                }
                EditorRule()
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    EditorIconButton("Open latest project", EditorIcon.PLAY, 42.dp, enabled = canChangeProject && recent != null) {
                        recent?.let(onOpen)
                    }
                    Text(recent?.title ?: "No media selected", modifier = Modifier.weight(1f),
                        color = StudioMuted, fontFamily = FontFamily.Monospace, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
                    Text("PREVIEW", color = accent, modifier = Modifier.padding(end = 4.dp),
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        item {
            EditorButton("Import video", EditorIcon.PLUS, Modifier.fillMaxWidth().height(48.dp),
                primary = true, enabled = canChangeProject, onClick = { onImport(StudioMode.VIDEO) })
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                EditorButton("Import audio", EditorIcon.PLUS, Modifier.weight(1f).height(44.dp),
                    enabled = canChangeProject, onClick = { onImport(StudioMode.AUDIO) })
                EditorButton("Extract audio", EditorIcon.EXPORT, Modifier.weight(1f).height(44.dp),
                    enabled = canChangeProject, onClick = { onImport(StudioMode.EXTRACT) })
            }
            EditorButton("Import SRT", EditorIcon.SCRIPT, Modifier.fillMaxWidth().height(44.dp),
                enabled = canChangeProject, onClick = { onImport(StudioMode.SUBTITLE_ONLY) })
        }
        item {
            Text("Recent projects", fontWeight = FontWeight.SemiBold, color = StudioInk,
                style = MaterialTheme.typography.titleMedium)
            if (projects.isEmpty()) Text("Projects appear here after you import video, audio or subtitles.",
                color = StudioMuted, style = MaterialTheme.typography.bodySmall)
        }
        items(projects, key = { it.id }) { project ->
            Row(Modifier.fillMaxWidth().clip(shape).border(1.dp, border, shape).background(surface)
                .clickable(enabled = canChangeProject, role = Role.Button) { onOpen(project) }.padding(12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(40.dp).background(raised, RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center) {
                    EditorGlyph(if (project.mode.video) EditorIcon.FRAME else EditorIcon.SCRIPT, accent, Modifier.size(19.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text(project.title, color = StudioInk, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        style = MaterialTheme.typography.labelLarge)
                    Text(project.mode.title, color = StudioMuted, style = MaterialTheme.typography.bodySmall)
                }
                Text("Open", color = accent, style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}
