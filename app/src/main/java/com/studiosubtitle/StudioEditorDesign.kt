package com.studiosubtitle

import java.util.Locale

internal enum class StudioLook(val nameShown: String, val sample: String, val font: String) {
    CREATOR_POP("Creator Pop", "POP", "sans-serif-condensed"),
    CLEAN_PILL("Clean Pill", "Clean", "sans-serif"),
    CINEMA_SERIF("Cinema Serif", "Cinema", "serif"),
    NEON_GLOW("Neon Glow", "NEON", "monospace"),
}

internal data class StudioCaptionStyle(
    val look: StudioLook,
    val size: Int,
    val opacity: Int,
    val radius: Int,
    val foreground: Int,
    val backdrop: Int,
    val caps: Boolean,
) {
    val glow: Boolean get() = look == StudioLook.NEON_GLOW
    val italic: Boolean get() = look == StudioLook.CINEMA_SERIF
    fun display(text: String): String = if (caps) text.uppercase(Locale.ROOT) else text
    companion object {
        fun forLook(look: StudioLook): StudioCaptionStyle = when (look) {
            StudioLook.CREATOR_POP -> StudioCaptionStyle(look, 15, 85, 8, 0xFFFFFF, 0x000000, true)
            StudioLook.CLEAN_PILL -> StudioCaptionStyle(look, 13, 95, 18, 0x0F172A, 0xFFFFFF, false)
            StudioLook.CINEMA_SERIF -> StudioCaptionStyle(look, 16, 0, 4, 0xFEF3C7, 0x000000, false)
            StudioLook.NEON_GLOW -> StudioCaptionStyle(look, 14, 35, 6, 0xE0F2FE, 0x020617, true)
        }
    }
}

data class StudioEditorExport(val extension: String, val mime: String, val body: String)
internal enum class StudioSidecar(val extension: String, val mime: String) {
    SRT("srt", "application/x-subrip"), VTT("vtt", "text/vtt"), ASS("ass", "text/plain"),
}

internal fun studioSidecar(
    kind: StudioSidecar, cues: List<Cue>, style: StudioCaptionStyle,
    x: Float, y: Float, aspect: Float,
): StudioEditorExport {
    val valid = cues.filter { it.startMs >= 0 && it.endMs > it.startMs && it.text.isNotBlank() }.sortedBy { it.startMs }
    val contents = when (kind) {
        StudioSidecar.SRT -> if (cues.any { it.sourceId != null }) Subtitle.projectSrt(cues, true) else Subtitle.srt(valid)
        StudioSidecar.VTT -> buildString {
            append("WEBVTT\n\n")
            valid.forEach { c ->
                appendLine("${editorTime(c.startMs)} --> ${editorTime(c.endMs)}")
                c.text.lines().map(String::trim).filter(String::isNotEmpty).forEach {
                    appendLine(it.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;"))
                }
                appendLine()
            }
        }
        StudioSidecar.ASS -> buildString {
            val height = 720
            val width = (height * aspect.coerceIn(0.25f, 4f)).toInt()
            val px = (x.coerceIn(0f, 1f) * width).toInt()
            val py = (y.coerceIn(0f, 1f) * height).toInt()
            fun bgr(rgb: Int, alpha: Int = 0) = String.format(
                Locale.ROOT, "&H%02X%02X%02X%02X", alpha, rgb and 255, (rgb ushr 8) and 255, (rgb ushr 16) and 255,
            )
            fun timestamp(cs: Long): String = String.format(Locale.ROOT, "%d:%02d:%02d.%02d",
                cs / 360000, cs / 6000 % 60, cs / 100 % 60, cs % 100)
            fun esc(text: String): String = text.lines().joinToString("\\N") {
                it.replace("\\", "＼").replace("{", "｛").replace("}", "｝")
            }
            val font = when (style.look) {
                StudioLook.CINEMA_SERIF -> "serif"
                StudioLook.NEON_GLOW -> "monospace"
                else -> "sans-serif"
            }
            val border = if (style.opacity > 0) 3 else 1
            val alpha = 255 - style.opacity.coerceIn(0, 100) * 255 / 100
            appendLine("[Script Info]")
            appendLine("ScriptType: v4.00+")
            appendLine("PlayResX: $width")
            appendLine("PlayResY: $height")
            appendLine("ScaledBorderAndShadow: yes")
            appendLine()
            appendLine("[V4+ Styles]")
            appendLine("Format: Name, Fontname, Fontsize, PrimaryColour, SecondaryColour, OutlineColour, BackColour, Bold, Italic, Underline, StrikeOut, ScaleX, ScaleY, Spacing, Angle, BorderStyle, Outline, Shadow, Alignment, MarginL, MarginR, MarginV, Encoding")
            appendLine("Style: Studio,$font,${style.size * 3},${bgr(style.foreground)},${bgr(style.foreground)},${bgr(style.backdrop, if (border == 3) alpha else 0)},${bgr(style.backdrop, alpha)},-1,${if (style.italic) -1 else 0},0,0,100,100,0,0,$border,2,0,5,20,20,20,1")
            appendLine()
            appendLine("[Events]")
            appendLine("Format: Layer, Start, End, Style, Name, MarginL, MarginR, MarginV, Effect, Text")
            valid.forEach { c ->
                val startCs = c.startMs / 10
                val endCs = maxOf(startCs + 1, c.endMs / 10)
                appendLine("Dialogue: 0,${timestamp(startCs)},${timestamp(endCs)},Studio,,0,0,0,,{\\pos($px,$py)}${esc(style.display(c.text))}")
            }
        }
    }
    return StudioEditorExport(kind.extension, kind.mime, contents)
}

private val studioFillerEdges = Regex("""^[\s.,!?、。！？…・]+|[\s.,!?、。！？…・]+$""")
private val studioStandaloneFillers = setOf("um", "uh", "erm", "えーと", "えっと", "あのー")
internal fun studioIsFillerCue(text: String): Boolean =
    text.lowercase(Locale.ROOT).replace(studioFillerEdges, "") in studioStandaloneFillers
