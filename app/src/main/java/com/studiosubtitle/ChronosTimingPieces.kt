package com.studiosubtitle

import kotlin.math.abs

/** Pure port of pinned WhisperJAV v1.10.4 timing_rules.py (MIT), in frame-relative seconds. */
internal object ChronosTimingPieces {
    data class Unit(val text: String, val startSec: Double, val endSec: Double)
    data class Segment(val onsetCs: Long?, val noSpeechProb: Float, val hasText: Boolean)
    private const val ENDS = "。？！…．.?!"
    private const val NO_CUT = "・･'\"＇＂’"

    private fun white(c: Char) =
        c in '\u0009'..'\u000d' || c in '\u001c'..'\u0020' || c == '\u0085' ||
        c == '\u00a0' || c == '\u1680' || c in '\u2000'..'\u200a' ||
        c in "\u2028\u2029\u202f\u205f\u3000"

    private fun japanese(c: Int) = c in 0x3040..0x30ff || c in 0x3400..0x4dbf ||
        c in 0x4e00..0x9fff || c in 0xf900..0xfaff || c in 0xff66..0xff9f ||
        c == '々'.code || c == '〆'.code || c == 'ヶ'.code

    private fun canCut(words: List<Unit>, i: Int): Boolean {
        val text = words[i].text
        val core = text.trimEnd(::white)
        if (core.isEmpty()) return false
        val cp = core.codePointBefore(core.length)
        if (cp <= Char.MAX_VALUE.code && cp.toChar() in ENDS) return true
        val type = Character.getType(cp)
        if ((type == Character.OTHER_PUNCTUATION.toInt() || type == Character.END_PUNCTUATION.toInt() ||
                type == Character.FINAL_QUOTE_PUNCTUATION.toInt()) &&
            (cp > Char.MAX_VALUE.code || cp.toChar() !in NO_CUT)) return true
        val next = words[i + 1].text.trimStart(::white)
        return text != core && japanese(cp) && next.isNotEmpty() && japanese(next.codePointAt(0))
    }

    /** The only normalization: match Python strip() at the outer edges of the concatenated word text. */
    fun text(part: List<Unit>): String = part.joinToString("") { it.text }.trim(::white)
    private fun onsets(segments: List<Segment>) = segments.mapNotNull {
        if (it.hasText && it.noSpeechProb.toDouble() < 0.6) it.onsetCs?.div(100.0) else null
    }

    fun pieces(words: List<Unit>, segments: List<Segment>, frameSec: Double, allowSplit: Boolean = true,
               alignerStart: Boolean = true, removable: ((String) -> Boolean)? = null): List<List<Unit>> {
        require(frameSec.isFinite() && frameSec >= 0 && words.all { it.startSec.isFinite() && it.endSec.isFinite() })
        if (words.isEmpty()) return emptyList()
        val timed = onsets(segments)
        val marks = if (allowSplit) (0 until words.lastIndex).filter { canCut(words, it) } else emptyList()
        val found = sortedMapOf<Int, Double>()
        for ((lo, hi) in timed.zipWithNext()) {
            if (hi <= lo) continue
            var best = -1
            var delta = Double.POSITIVE_INFINITY
            for (i in marks) {
                val t = words[i].endSec
                val d = abs(hi - t)
                if (t in lo..hi && d < delta) { best = i; delta = d } // first mark wins exact ties
            }
            if (best >= 0 && best !in found) found[best] = hi // keep earliest assignment to a mark
        }
        val groups = mutableListOf<MutableList<Unit>>()
        val starts = mutableListOf<Double?>(timed.firstOrNull()?.coerceAtLeast(0.0)?.takeIf { it < frameSec })
        var begin = 0
        for ((i, next) in found) {
            groups += words.subList(begin, i + 1).toMutableList()
            starts += next
            begin = i + 1
        }
        groups += words.subList(begin, words.size).toMutableList()

        if (removable != null) {
            var i = 0
            while (i < groups.size && groups.size > 1) {
                if (!removable(text(groups[i]))) { i++; continue }
                if (i < groups.lastIndex) {
                    groups[i + 1].addAll(0, groups[i]); starts[i + 1] = starts[i]
                } else groups[i - 1].addAll(groups[i])
                groups.removeAt(i)
                starts.removeAt(i)
                i = maxOf(0, i - 1)
            }
        }
        val result = mutableListOf<MutableList<Unit>>()
        for ((i, group) in groups.withIndex()) {
            val start = if (alignerStart) (if (i == 0) null else group.first().startSec) else starts[i]
            val previous = result.lastOrNull()
            if (previous != null && (start == null || start <= previous.first().startSec || start >= frameSec)) {
                previous.addAll(group)
                continue
            }
            if (start != null) for (j in group.indices) {
                val w = group[j]
                if (w.startSec < start) group[j] = w.copy(startSec = start, endSec = maxOf(w.endSec, start))
            }
            result += group
        }
        for (i in 0 until result.lastIndex) {
            val group = result[i]
            val next = result[i + 1].first().startSec
            val last = group.last()
            group[group.lastIndex] = last.copy(startSec = minOf(last.startSec, next), endSec = next)
        }
        return result.map { group -> group.map { w ->
            val start = w.startSec.coerceIn(0.0, frameSec)
            w.copy(startSec = start, endSec = w.endSec.coerceIn(start, frameSec))
        } }
    }
}
