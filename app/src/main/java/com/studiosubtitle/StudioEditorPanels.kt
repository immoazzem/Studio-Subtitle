package com.studiosubtitle

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

internal fun studioRgb(rgb: Int) = Color(0xff000000.toInt() or rgb)

@Composable
internal fun StudioStyledCaption(text: String, style: StudioCaptionStyle, scale: Float, modifier: Modifier = Modifier, accent: Int? = null) {
    val foreground = studioRgb(accent ?: style.foreground)
    Text(
        style.display(text), modifier = modifier
            .background(studioRgb(style.backdrop).copy(alpha = style.opacity / 100f), RoundedCornerShape(style.radius.dp))
            .padding(horizontal = 8.dp, vertical = 3.dp),
        style = TextStyle(
            color = foreground,
            fontSize = (style.size * scale).sp,
            lineHeight = (style.size * scale * 1.2f).sp,
            fontWeight = FontWeight.Bold,
            fontStyle = if (style.italic) FontStyle.Italic else FontStyle.Normal,
            fontFamily = when (style.look) {
                StudioLook.CINEMA_SERIF -> FontFamily.Serif
                StudioLook.NEON_GLOW -> FontFamily.Monospace
                else -> FontFamily.SansSerif
            },
            shadow = if (style.glow) Shadow(studioRgb(0x38BDF8), blurRadius = 12f) else
                if (style.opacity < 25) Shadow(Color.Black, blurRadius = 6f) else null,
        ),
    )
}

@Composable
internal fun StudioStylePanel(style: StudioCaptionStyle, onChange: (StudioCaptionStyle) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("Creator presets", style = MaterialTheme.typography.titleSmall)
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            StudioLook.entries.forEach { look ->
                val active = look == style.look
                Card(
                    modifier = Modifier.selectable(
                        selected = active, role = Role.RadioButton, onClick = { onChange(StudioCaptionStyle.forLook(look)) },
                    ).border(
                        if (active) 2.dp else 1.dp,
                        if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        RoundedCornerShape(12.dp),
                    ),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        StudioStyledCaption(look.sample, StudioCaptionStyle.forLook(look), .84f)
                        Text(look.nameShown, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        StudioDesignSlider("Font size", "${style.size} sp", style.size, 11..22) { onChange(style.copy(size = it)) }
        StudioDesignSlider("Pill backdrop opacity", "${style.opacity}%", style.opacity, 0..100) { onChange(style.copy(opacity = it)) }
        StudioDesignSlider("Corner radius", "${style.radius} dp", style.radius, 0..20) { onChange(style.copy(radius = it)) }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            FilterChip(selected = style.caps, onClick = { onChange(style.copy(caps = !style.caps)) },
                label = { Text("ALL CAPS") })
            StudioSwatches(
                listOf("White" to 0xFFFFFF, "Yellow" to 0xFACC15, "Sky" to 0x38BDF8, "Slate" to 0x0F172A),
                style.foreground,
            ) { onChange(style.copy(foreground = it)) }
        }
        Text("Preview style is saved on this device. SRT and VTT are plain subtitles; ASS carries basic styling.",
            style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
internal fun StudioAnimatePanel(active: Boolean, accent: Int, pop: Boolean, onActive: (Boolean) -> Unit,
                                onAccent: (Int) -> Unit, onPop: (Boolean) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically) {
            Text("Active caption highlight")
            Switch(checked = active, onCheckedChange = onActive)
        }
        Text("Uses real caption timing. Word-by-word karaoke requires word timestamps and is not available here.",
            style = MaterialTheme.typography.bodySmall)
        Text("Highlight color", style = MaterialTheme.typography.titleSmall)
        StudioSwatches(listOf("Yellow" to 0xFACC15, "Sky" to 0x38BDF8, "Green" to 0x4ADE80,
            "Pink" to 0xF472B6, "Blue" to 0xA8C7FA), accent, onAccent)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Caption pop")
            FilterChip(selected = !pop, onClick = { onPop(false) }, label = { Text("1.0×") })
            FilterChip(selected = pop, onClick = { onPop(true) }, label = { Text("1.12×") })
        }
        Text("Highlight and pop are preview only.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun StudioDesignSlider(label: String, valueShown: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(valueShown, style = MaterialTheme.typography.labelMedium)
        }
        Slider(value = value.toFloat(), onValueChange = { onChange(it.roundToInt()) },
            valueRange = range.first.toFloat()..range.last.toFloat(),
            modifier = Modifier.semantics { contentDescription = label })
    }
}

@Composable
private fun StudioSwatches(colors: List<Pair<String, Int>>, selected: Int, pick: (Int) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        colors.forEach { (name, value) ->
            Box(
                Modifier.size(40.dp).semantics { contentDescription = name }
                    .selectable(selected = value == selected, role = Role.RadioButton, onClick = { pick(value) }),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.size(23.dp).background(studioRgb(value), CircleShape)
                    .border(if (value == selected) 3.dp else 1.dp, MaterialTheme.colorScheme.onSurface, CircleShape))
            }
        }
    }
}
