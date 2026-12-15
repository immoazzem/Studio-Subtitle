package com.studiosubtitle

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
internal fun StudioEditorCanvas(
    ratio: Float, ratioText: String, height: Dp, playing: Boolean, caption: String?, style: StudioCaptionStyle, x: Float, y: Float,
    onPosition: (Float, Float) -> Unit, safe: Boolean, onSafe: () -> Unit,
    removable: Int, onClean: () -> Unit, accent: Int?, pop: Boolean, activeCueStart: Long?,
    video: @Composable (() -> Unit)?, previewError: String?,
) {
    val shape = RoundedCornerShape(14.dp)
    val primary = MaterialTheme.colorScheme.primary
    val haptic = LocalHapticFeedback.current
    val position by rememberUpdatedState(Offset(x, y))
    val onPositionUpdated by rememberUpdatedState(onPosition)
    var moving by remember { mutableStateOf(false) }
    var labelSize by remember { mutableStateOf(IntSize.Zero) }
    val cueScale = remember { Animatable(1f) }
    LaunchedEffect(pop, activeCueStart) {
        cueScale.snapTo(if (pop && activeCueStart != null) 1.12f else 1f)
        if (cueScale.value > 1f) cueScale.animateTo(1f, animationSpec = tween(200))
    }
    BoxWithConstraints(
        Modifier.fillMaxWidth().height(height).background(StudioVoid),
        contentAlignment = Alignment.Center,
    ) {
        val inset = if (height >= 80.dp) 16.dp else 6.dp
        val capWidth = (maxWidth - inset).coerceAtLeast(1.dp)
        val capHeight = (maxHeight - inset).coerceAtLeast(1.dp)
        val previewWidth = minOf(capWidth, capHeight * ratio)
        val previewHeight = minOf(capHeight, previewWidth / ratio)
        val widthPx = with(LocalDensity.current) { previewWidth.toPx().coerceAtLeast(1f) }
        val heightPx = with(LocalDensity.current) { previewHeight.toPx().coerceAtLeast(1f) }
        val inDanger = video != null && (
            (x * widthPx + labelSize.width / 2f) / widthPx > .85f ||
            (y * heightPx + labelSize.height / 2f) / heightPx > .80f
        )
        Box(
            Modifier.size(previewWidth, previewHeight).clip(shape)
                .background(Brush.verticalGradient(listOf(studioRgb(0x131B2E), studioRgb(0x090D16))))
                .border(1.dp, Color.White.copy(alpha = .14f), shape),
            contentAlignment = Alignment.Center,
        ) {
            video?.invoke()
            if ((safe && video != null) || moving) Canvas(Modifier.fillMaxSize()) {
                if (safe && video != null) {
                    drawRect(Color.Red.copy(alpha = .15f), Offset(size.width * .85f, 0f),
                        Size(size.width * .15f, size.height * .8f))
                    drawRect(Color.Red.copy(alpha = .2f), Offset(0f, size.height * .8f),
                        Size(size.width, size.height * .2f))
                    drawLine(Color.White.copy(alpha = .55f), Offset(size.width * .85f, 0f),
                        Offset(size.width * .85f, size.height), strokeWidth = 1.dp.toPx())
                    drawLine(Color.White.copy(alpha = .55f), Offset(0f, size.height * .8f),
                        Offset(size.width, size.height * .8f), strokeWidth = 1.dp.toPx())
                }
                if (moving && x == .5f) drawLine(primary, Offset(size.width / 2, 0f), Offset(size.width / 2, size.height))
                if (moving && y == .5f) drawLine(primary, Offset(0f, size.height / 2), Offset(size.width, size.height / 2))
            }
            if (caption != null) {
                StudioStyledCaption(
                    caption, style, 1f,
                    Modifier.offset {
                        val halfW = labelSize.width / 2f
                        val halfH = labelSize.height / 2f
                        IntOffset(
                            (x * widthPx).coerceIn(minOf(halfW, widthPx / 2f), maxOf(widthPx - halfW, widthPx / 2f))
                                .minus(widthPx / 2f).roundToInt(),
                            (y * heightPx).coerceIn(minOf(halfH, heightPx / 2f), maxOf(heightPx - halfH, heightPx / 2f))
                                .minus(heightPx / 2f).roundToInt(),
                        )
                    }.widthIn(max = previewWidth * .88f)
                        .onSizeChanged { labelSize = it }
                        .scale(cueScale.value)
                        .then(if (moving) Modifier.border(1.dp,
                            if (safe && inDanger) Color.Red else primary, RoundedCornerShape(style.radius.dp)) else Modifier)
                        .pointerInput(widthPx, heightPx, haptic) {
                            var raw = Offset.Zero
                            var snapped = false
                            detectDragGestures(
                                onDragStart = { raw = position; snapped = false; moving = true },
                                onDragEnd = { moving = false },
                                onDragCancel = { moving = false },
                            ) { change, movement ->
                                change.consume()
                                raw = Offset((raw.x + movement.x / widthPx).coerceIn(.08f, .92f),
                                    (raw.y + movement.y / heightPx).coerceIn(.10f, .90f))
                                val xSnap = abs(raw.x - .5f) < .045f
                                val ySnap = abs(raw.y - .5f) < .035f
                                if (!snapped && (xSnap || ySnap)) haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                                snapped = xSnap || ySnap
                                onPositionUpdated(if (xSnap) .5f else raw.x, if (ySnap) .5f else raw.y)
                            }
                        }, accent,
                )
            }
        }
        Text(ratioText + if (playing) "  •  PLAY" else "", fontFamily = FontFamily.Monospace,
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.align(Alignment.TopStart).padding(8.dp)
                .background(Color.Black.copy(alpha = .7f), RoundedCornerShape(6.dp))
                .padding(horizontal = 6.dp, vertical = 3.dp))
        if (height >= 80.dp) Column(Modifier.align(Alignment.TopEnd).padding(horizontal = 8.dp, vertical = 4.dp),
            horizontalAlignment = Alignment.End) {
            if (video != null) EditorButton("Safe zone", EditorIcon.FRAME, Modifier.height(39.dp),
                selected = safe, onClick = onSafe)
            if (removable > 0) EditorButton("Clean fillers ($removable)", modifier = Modifier.height(39.dp),
                onClick = onClean)
        }
        if (previewError != null) Text(previewError, modifier = Modifier.align(Alignment.Center)
            .padding(10.dp).background(StudioPanel, shape).padding(9.dp),
            color = StudioInk, style = MaterialTheme.typography.labelSmall)
        if (safe && inDanger && caption != null) {
            Text("Caption overlaps safe-zone guide", color = Color.White, style = MaterialTheme.typography.labelSmall,
                modifier = Modifier.align(Alignment.BottomCenter).padding(5.dp)
                    .background(studioRgb(0x9B2525), RoundedCornerShape(6.dp)).padding(4.dp))
        }
    }
}
