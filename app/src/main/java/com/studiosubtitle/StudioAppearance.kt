package com.studiosubtitle
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

enum class StudioAppearance(val label: String) {
    NOIR("Noir"), EMERALD("Emerald"), VIOLET("Violet"), AMBER("Amber");
    fun save(context: Context) {
        context.getSharedPreferences("studio-appearance", Context.MODE_PRIVATE).edit().putString("theme", name).apply()
    }
    companion object {
        fun read(context: Context): StudioAppearance {
            val saved = context.getSharedPreferences("studio-appearance", Context.MODE_PRIVATE).getString("theme", null)
            return entries.firstOrNull { it.name == saved } ?: NOIR
        }
    }
}
internal data class AppearancePalette(
    val void: Color, val base: Color, val panel: Color, val raised: Color, val stroke: Color,
    val accent: Color, val onAccent: Color, val signal: Color,
    val ink: Color = Color(0xFFE7EDF6), val muted: Color = Color(0xFFA3ACC0), val dim: Color = Color(0xFF8895AB),
)
private fun paletteFor(choice: StudioAppearance) = when (choice) {
    StudioAppearance.NOIR -> AppearancePalette(Color(0xFF08090C), Color(0xFF0D0F12), Color(0xFF171A21), Color(0xFF1F242D),
        Color(0xFF2A303C), Color(0xFFA8C7FA), Color(0xFF062E6F), Color(0xFF38BDF8))
    StudioAppearance.EMERALD -> AppearancePalette(Color(0xFF080E0B), Color(0xFF0B1511), Color(0xFF13221B), Color(0xFF1C3028),
        Color(0xFF2A4339), Color(0xFF92E6C4), Color(0xFF12382A), Color(0xFF62E2AE))
    StudioAppearance.VIOLET -> AppearancePalette(Color(0xFF0E0914), Color(0xFF140E1C), Color(0xFF20172C), Color(0xFF2C203D),
        Color(0xFF413057), Color(0xFFD1B8FF), Color(0xFF37215C), Color(0xFFBE9AFF))
    StudioAppearance.AMBER -> AppearancePalette(Color(0xFF100B07), Color(0xFF18100A), Color(0xFF251A10), Color(0xFF332417),
        Color(0xFF4A3624), Color(0xFFF5CF8A), Color(0xFF482D0D), Color(0xFFF7B95D))
}
internal val LocalStudioAppearance = staticCompositionLocalOf { paletteFor(StudioAppearance.NOIR) }

@Composable
fun StudioAppearanceTheme(choice: StudioAppearance, content: @Composable () -> Unit) {
    val p = paletteFor(choice)
    CompositionLocalProvider(LocalStudioAppearance provides p) {
        MaterialTheme(colorScheme = darkColorScheme(
            primary = p.accent, onPrimary = p.onAccent, primaryContainer = p.raised, onPrimaryContainer = p.accent,
            secondary = p.signal, onSecondary = p.onAccent, secondaryContainer = p.raised, onSecondaryContainer = p.ink,
            background = p.base, onBackground = p.ink, surface = p.panel, onSurface = p.ink,
            surfaceVariant = p.raised, onSurfaceVariant = p.muted, outline = p.dim, outlineVariant = p.stroke,
            surfaceContainerLowest = p.void, surfaceContainerLow = p.base, surfaceContainer = p.panel,
            surfaceContainerHigh = p.raised, surfaceContainerHighest = p.raised,
        ), content = content)
    }
}
@Composable
fun StudioThemePicker(choice: StudioAppearance, onChoice: (StudioAppearance) -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("App theme", color = StudioInk, style = MaterialTheme.typography.titleMedium)
        Text("Changes the app, not caption styles.", color = StudioMuted, style = MaterialTheme.typography.bodySmall)
        StudioAppearance.entries.chunked(2).forEach { options ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                options.forEach { item ->
                    EditorButton(item.label, modifier = Modifier.weight(1f), selected = choice == item,
                        onClick = { onChoice(item) })
                }
            }
        }
    }
}
