package com.studiosubtitle

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal val StudioVoid: Color
    @Composable get() = LocalStudioAppearance.current.void
internal val StudioBase: Color
    @Composable get() = LocalStudioAppearance.current.base
internal val StudioPanel: Color
    @Composable get() = LocalStudioAppearance.current.panel
internal val StudioRaised: Color
    @Composable get() = LocalStudioAppearance.current.raised
internal val StudioStroke: Color
    @Composable get() = LocalStudioAppearance.current.stroke
internal val StudioBlue: Color
    @Composable get() = LocalStudioAppearance.current.accent
internal val StudioOnBlue: Color
    @Composable get() = LocalStudioAppearance.current.onAccent
internal val StudioInk: Color
    @Composable get() = LocalStudioAppearance.current.ink
internal val StudioMuted: Color
    @Composable get() = LocalStudioAppearance.current.muted
internal val StudioDim: Color
    @Composable get() = LocalStudioAppearance.current.dim

internal enum class EditorIcon { BACK, MORE, UNDO, REDO, EXPORT, PLAY, PAUSE, SCRIPT, STYLE, ANIMATE, EDIT, SPLIT, MERGE, PLUS, CLOSE, FRAME }

@Composable
internal fun StudioEditorHeader(
    title: String, back: (() -> Unit)?, tools: (() -> Unit)?,
    undoEnabled: Boolean, redoEnabled: Boolean, exportEnabled: Boolean,
    onUndo: () -> Unit, onRedo: () -> Unit, onExport: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().height(48.dp).background(StudioBase)) {
        Row(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (back != null) EditorIconButton("Back to projects", EditorIcon.BACK, 41.dp, click = back)
            Column(
                Modifier.weight(1f).then(
                    if (tools != null) Modifier.clickable(role = Role.Button, onClick = tools) else Modifier
                ).padding(horizontal = 3.dp),
            ) {
                Text(title, color = StudioInk, fontWeight = FontWeight.SemiBold, maxLines = 1,
                    overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelLarge)
                Text("Local draft", color = StudioMuted, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.labelSmall)
            }
            if (tools != null) EditorIconButton("Project tools", EditorIcon.MORE, 34.dp, click = tools)
            EditorIconButton("Undo", EditorIcon.UNDO, 34.dp, undoEnabled, onUndo)
            EditorIconButton("Redo", EditorIcon.REDO, 34.dp, redoEnabled, onRedo)
            EditorButton("Export", EditorIcon.EXPORT, enabled = exportEnabled, primary = true,
                modifier = Modifier.height(39.dp), onClick = onExport)
        }
        EditorRule()
    }
}

@Composable
internal fun StudioEditorTabs(tab: String, onSelect: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().height(40.dp).background(StudioBase)) {
        Row(
            Modifier.fillMaxWidth().weight(1f).padding(horizontal = 10.dp, vertical = 4.dp).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf("Script" to EditorIcon.SCRIPT, "Style" to EditorIcon.STYLE, "Animate" to EditorIcon.ANIMATE)
                .forEach { (name, icon) ->
                    val active = tab == name
                    val shape = CircleShape
                    Row(
                        Modifier.weight(1f).fillMaxSize().clip(shape)
                            .then(if (active) Modifier.background(StudioBlue.copy(alpha = .14f))
                                .border(1.dp, StudioBlue.copy(alpha = .30f), shape) else Modifier)
                            .selectable(active, role = Role.Tab, onClick = { onSelect(name) }),
                        horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        EditorGlyph(icon, if (active) StudioBlue else StudioMuted, Modifier.size(14.dp))
                        Text(name, color = if (active) StudioBlue else StudioMuted, fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    }
                }
        }
        EditorRule()
    }
}

@Composable internal fun EditorRule() = Box(Modifier.fillMaxWidth().height(1.dp).background(StudioStroke.copy(alpha = .65f)))

@Composable
internal fun EditorButton(
    label: String, icon: EditorIcon? = null, modifier: Modifier = Modifier,
    enabled: Boolean = true, primary: Boolean = false, selected: Boolean = false, onClick: () -> Unit,
) {
    val shape = if (primary || selected) CircleShape else RoundedCornerShape(9.dp)
    val fill = when {
        primary && enabled -> StudioBlue
        selected && enabled -> StudioBlue.copy(alpha = .17f)
        else -> StudioRaised
    }
    val color = when {
        !enabled -> StudioDim
        primary -> StudioOnBlue
        selected -> StudioBlue
        else -> StudioInk
    }
    Box(modifier.clip(shape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .padding(horizontal = if (primary) 0.dp else 1.dp),
        contentAlignment = Alignment.Center) {
        Row(Modifier.height(if (primary) 32.dp else 30.dp).background(fill, shape)
            .then(if (!primary) Modifier.border(1.dp, if (selected) StudioBlue.copy(alpha = .36f) else StudioStroke, shape)
            else Modifier).padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
            if (icon != null) EditorGlyph(icon, if (primary) color else if (enabled) StudioBlue else StudioDim,
                Modifier.size(13.dp))
            Text(label, color = color, style = MaterialTheme.typography.labelMedium, fontWeight = FontWeight.SemiBold, maxLines = 1)
        }
    }
}

@Composable
internal fun EditorIconButton(
    label: String, icon: EditorIcon, size: Dp = 40.dp,
    enabled: Boolean = true, click: () -> Unit,
) {
    Box(Modifier.size(size, 42.dp).clip(CircleShape)
        .clickable(enabled = enabled, role = Role.Button, onClick = click)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        EditorGlyph(icon, if (enabled) StudioInk else StudioDim, Modifier.size(17.dp))
    }
}

@Composable
internal fun EditorTransportButton(playing: Boolean, enabled: Boolean, onClick: () -> Unit) {
    Box(Modifier.size(43.dp, 42.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = if (playing) "Pause" else "Play" }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(29.dp).background(if (enabled) StudioBlue else StudioStroke, CircleShape),
            contentAlignment = Alignment.Center) {
            EditorGlyph(if (playing) EditorIcon.PAUSE else EditorIcon.PLAY, if (enabled) StudioOnBlue else StudioDim,
                Modifier.size(14.dp))
        }
    }
}

@Composable
internal fun EditorGlyph(icon: EditorIcon, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val unit = minOf(size.width, size.height) / 24f
        fun pt(x: Int, y: Int) = Offset(x * unit, y * unit)
        fun line(x: Int, y: Int, xx: Int, yy: Int) =
            drawLine(tint, pt(x, y), pt(xx, yy), strokeWidth = 2f * unit, cap = StrokeCap.Round)
        fun poly(vararg values: Int) {
            values.toList().chunked(2).zipWithNext().forEach { (a, b) -> line(a[0], a[1], b[0], b[1]) }
        }
        when (icon) {
            EditorIcon.BACK -> { poly(13, 5, 6, 12, 13, 19); line(6, 12, 21, 12) }
            EditorIcon.MORE -> { for (y in listOf(5, 12, 19)) drawCircle(tint, 1.7f * unit, pt(12, y)) }
            EditorIcon.UNDO -> { poly(8, 5, 3, 10, 8, 15); poly(3, 10, 15, 10, 20, 14, 20, 19) }
            EditorIcon.REDO -> { poly(16, 5, 21, 10, 16, 15); poly(21, 10, 9, 10, 4, 14, 4, 19) }
            EditorIcon.EXPORT -> { poly(4, 15, 4, 20, 20, 20, 20, 15); line(12, 3, 12, 15); poly(8, 11, 12, 15, 16, 11) }
            EditorIcon.PLAY -> drawPath(Path().apply {
                moveTo(7 * unit, 3 * unit); lineTo(21 * unit, 12 * unit); lineTo(7 * unit, 21 * unit); close()
            }, tint)
            EditorIcon.PAUSE -> {
                drawRect(tint, pt(6, 4), Size(4 * unit, 16 * unit))
                drawRect(tint, pt(14, 4), Size(4 * unit, 16 * unit))
            }
            EditorIcon.SCRIPT -> { line(3, 6, 21, 6); line(3, 12, 21, 12); line(3, 18, 15, 18) }
            EditorIcon.STYLE -> {
                drawCircle(tint, 8 * unit, pt(12, 12), style = Stroke(2 * unit))
                drawCircle(tint, 1.4f * unit, pt(8, 9)); drawCircle(tint, 1.4f * unit, pt(14, 7))
                drawCircle(tint, 1.4f * unit, pt(16, 13))
            }
            EditorIcon.ANIMATE -> poly(13, 3, 5, 14, 11, 14, 10, 21, 19, 10, 13, 10, 13, 3)
            EditorIcon.EDIT -> poly(5, 15, 4, 20, 9, 19, 20, 8, 16, 4, 5, 15)
            EditorIcon.SPLIT -> { line(3, 12, 8, 12); line(16, 12, 21, 12); line(12, 4, 12, 20); poly(5, 9, 8, 12, 5, 15); poly(19, 9, 16, 12, 19, 15) }
            EditorIcon.MERGE -> { poly(4, 6, 12, 13, 20, 6); line(12, 13, 12, 20); poly(8, 16, 12, 20, 16, 16) }
            EditorIcon.PLUS -> { line(4, 12, 20, 12); line(12, 4, 12, 20) }
            EditorIcon.CLOSE -> { line(6, 6, 18, 18); line(18, 6, 6, 18) }
            EditorIcon.FRAME -> { poly(4, 9, 4, 4, 9, 4); poly(15, 4, 20, 4, 20, 9)
                poly(20, 15, 20, 20, 15, 20); poly(9, 20, 4, 20, 4, 15) }
        }
    }
}
