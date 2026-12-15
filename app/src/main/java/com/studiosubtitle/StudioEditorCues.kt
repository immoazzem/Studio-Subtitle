package com.studiosubtitle

import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToLong

internal fun editorTime(ms: Long): String {
    val safe = ms.coerceAtLeast(0L)
    return String.format(Locale.ROOT, "%02d:%02d:%02d.%03d",
        safe / 3_600_000, safe / 60_000 % 60, safe / 1000 % 60, safe % 1000)
}

internal fun parseEditorTime(raw: String): Long? {
    val text = raw.trim().replace(',', '.')
    val match = Regex("""(\d{1,5}):(\d{2}):(\d{2})(?:\.(\d{1,3}))?""").matchEntire(text) ?: return null
    val (h, m, s, fraction) = match.destructured
    if (m.toInt() >= 60 || s.toInt() >= 60) return null
    return h.toLong() * 3_600_000L + m.toLong() * 60_000L + s.toLong() * 1000L +
        fraction.padEnd(3, '0').toLong()
}

internal fun studioSplitCue(cue: Cue, playhead: Long): List<Cue>? {
    if (cue.endMs - cue.startMs < 2 || cue.text.isBlank()) return null
    val splitAt = if (playhead > cue.startMs && playhead < cue.endMs) playhead
        else cue.startMs + (cue.endMs - cue.startMs) / 2
    val text = cue.text.trim()
    val chars = text.codePointCount(0, text.length)
    if (chars < 2) return null
    val ratio = (splitAt - cue.startMs).toDouble() / (cue.endMs - cue.startMs)
    val charIndex = (ratio * chars).roundToLong().toInt().coerceIn(1, chars - 1)
    val preferred = text.offsetByCodePoints(0, charIndex)
    val whitespaceCuts = (1 until text.lastIndex).filter { text[it].isWhitespace() }
    val nearWordBreak = whitespaceCuts.minByOrNull { abs(it - preferred) }
    // Japanese frequently has no inter-word whitespace. Split at a Unicode code point, never inside a surrogate.
    val cut = nearWordBreak?.takeIf { abs(it - preferred) <= 8 } ?: preferred
    val first = text.substring(0, cut).trim()
    val second = text.substring(cut).trim()
    if (first.isEmpty() || second.isEmpty()) return null
    return listOf(Cue(cue.startMs, splitAt, first), Cue(splitAt, cue.endMs, second))
}

