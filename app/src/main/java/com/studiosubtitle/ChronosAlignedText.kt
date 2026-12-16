package com.studiosubtitle

/**
 * Frame-relative text attachment from WhisperJAV v1.10.4 CrispASR aligner
 * units_from_binding. Timed units locate the original text; they do not replace it.
 */
internal object ChronosAlignedText {
    data class Unit(val text: String, val startSec: Double, val endSec: Double)

    fun attach(text: String, words: List<Unit>, frameSec: Double): List<Unit> {
        if (text.isEmpty() || text.codePoints().allMatch(::isSpace) || words.isEmpty()) return emptyList()
        val result = mutableListOf<Unit>()
        var position = 0
        for (word in words) {
            val begin = position
            var first = -1
            var offset = 0
            while (offset < word.text.length) {
                val needle = word.text.codePointAt(offset)
                offset += Character.charCount(needle)
                if (isSpace(needle)) continue
                while (position < text.length) {
                    val here = text.codePointAt(position)
                    if (here == needle) break
                    if (!skippable(here)) return emptyList()
                    position += Character.charCount(here)
                }
                if (position == text.length) return emptyList()
                if (first < 0) first = position
                position += Character.charCount(needle)
            }
            if (first < 0) continue
            val withLead = if (first > begin && result.isNotEmpty()) {
                val prev = result.last()
                result[result.lastIndex] = prev.copy(text = prev.text + text.substring(begin, first))
                first
            } else begin
            result += Unit(text.substring(withLead, position), word.startSec, maxOf(word.startSec, word.endSec))
        }

        if (result.isEmpty()) return emptyList()
        var rest = position
        while (rest < text.length) {
            val cp = text.codePointAt(rest)
            if (!skippable(cp)) return emptyList()
            rest += Character.charCount(cp)
        }
        val last = result.lastIndex
        result[last] = result[last].copy(text = result[last].text + text.substring(position),
            endSec = if (frameSec != 0.0) maxOf(result[last].startSec, frameSec) else result[last].endSec)

        for (i in 0 until last) {
            val unit = result[i]
            var cut = unit.text.length
            while (cut > 0) {
                val cp = unit.text.codePointBefore(cut)
                val type = Character.getType(cp)
                if (type != Character.START_PUNCTUATION.toInt() && type != Character.INITIAL_QUOTE_PUNCTUATION.toInt()) break
                cut -= Character.charCount(cp)
            }
            if (cut in 1 until unit.text.length) {
                result[i] = unit.copy(text = unit.text.substring(0, cut))
                val next = result[i + 1]
                result[i + 1] = next.copy(text = unit.text.substring(cut) + next.text)
            }
        }
        return result
    }

    // Python str.isspace(): Java isWhitespace intentionally excludes a few immutable spaces.
    private fun isSpace(cp: Int): Boolean =
        cp in 0x09..0x0d || cp in 0x1c..0x20 || cp == 0x85 || cp == 0xa0 ||
            cp == 0x1680 || cp in 0x2000..0x200a || cp in 0x2028..0x2029 ||
            cp == 0x202f || cp == 0x205f || cp == 0x3000

    private fun skippable(cp: Int): Boolean =
        isSpace(cp) || when (Character.getType(cp)) {
            Character.CONNECTOR_PUNCTUATION.toInt(), Character.DASH_PUNCTUATION.toInt(),
            Character.START_PUNCTUATION.toInt(), Character.END_PUNCTUATION.toInt(),
            Character.INITIAL_QUOTE_PUNCTUATION.toInt(), Character.FINAL_QUOTE_PUNCTUATION.toInt(),
            Character.OTHER_PUNCTUATION.toInt(), Character.MATH_SYMBOL.toInt(),
            Character.CURRENCY_SYMBOL.toInt(), Character.MODIFIER_SYMBOL.toInt(),
            Character.OTHER_SYMBOL.toInt() -> true
            else -> false
        }
}
