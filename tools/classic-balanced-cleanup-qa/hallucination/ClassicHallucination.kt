package com.studiosubtitle

import java.util.Locale
import java.util.regex.Pattern

/** Strict Japanese offline fixture adapter for WhisperJAV 18d29a5. Not the mutable online database. */
internal class ClassicHallucination(exact: Collection<String>, rules: List<ClassicHallucinationRule>) {
    private val raw = exact.toHashSet()
    private val normalized = exact.mapNotNull { normalize(it).ifEmpty { null } }.toHashSet()
    private val patterns = rules.filter { it.confidence >= 0.5 }.map { rule ->
        val pythonWhitespace = "[\\x09-\\x0d\\x1c-\\x20\\u0085\\u00a0\\u1680\\u2000-\\u200a\\u2028\\u2029\\u202f\\u205f\\u3000]"
        val syntax = rule.pattern.replace("\\s", pythonWhitespace).replace("\\d", "\\p{Nd}")
        Pattern.compile(syntax, Pattern.UNIX_LINES).toRegex() to rule
    }

    fun clean(text: String): String {
        if (raw.isEmpty() || text.all(::pythonSpace)) return text
        val stripped = text.trim(::pythonSpace)
        var inner = stripped
        var wrapped = false
        while (true) {
            if (wrappers.none { (l,r) -> inner.length > 2 && inner.first() == l && inner.last() == r }) break
            wrapped = true
            inner = inner.substring(1,inner.length-1).trim(::pythonSpace)
        }
        if (wrapped && inner.isNotEmpty()) return ""
        if (text.codePoints().anyMatch { it in 0x2600..0x26ff || it in 0x2702..0x27b0 || it in 0x1f300..0x1faff }) return ""
        val lower = stripped.lowercase(Locale.ROOT)
        if (lower in raw) return ""
        val tail = trailing.replace(lower, "").trim(::pythonSpace)
        if (tail.isNotEmpty() && tail != lower && tail in raw) return ""
        val normalizedText = normalize(text)
        if (normalizedText.isNotEmpty() && normalizedText in normalized) return ""
        var current = lower
        var changed = false
        for ((pattern, rule) in patterns) {
            if (!pattern.containsMatchIn(current)) continue
            if (rule.category in wholeLine) return ""
            val slice = slicing.matchEntire(rule.replacement)
            val next = pattern.replace(current) { m ->
                if (slice == null) {
                    // Pinned v09 contains only empty and slice replacements.
                    require(rule.replacement.isEmpty() || rule.replacement.startsWith("\${"))
                    ""
                } else {
                    val capture = m.groups.getOrNullValue(slice.groupValues[1].toInt())
                    if (capture == null) "" else {
                        val count = minOf(slice.groupValues[2].toInt(), capture.codePointCount(0, capture.length))
                        capture.substring(0, capture.offsetByCodePoints(0, count))
                    }
                }
            }
            if (next != current) { changed = true; current = next.trim(::pythonSpace) }
        }
        return if (changed) current else text
    }

    private fun MatchGroupCollection.getOrNullValue(i: Int): String? =
        if (i in indices) get(i)?.value else null

    private companion object {
        const val remove = " \t\n\r\u000b\u000c　\"'`‘’“”「」『』.,!?;:-．，！？；：。、・…〜〰～ ~"
        val wrappers = listOf('(' to ')','[' to ']','{' to '}','（' to '）','［' to '］','｛' to '｝','【' to '】','『' to '』','「' to '」','《' to '》','★' to '★')
        val trailing = Pattern.compile("[。！!？?～〜~♪☆♡♥❤💕💛]+$", Pattern.UNIX_LINES).toRegex()
        val slicing = Regex("""\$\{([0-9]+):0:([0-9]+)\}""")
        val wholeLine = setOf("closing_phrase","meta_reference","media_reference","nonsensical")
        fun pythonSpace(ch: Char) = ch in '\u0009'..'\u000d' || ch in '\u001c'..'\u0020' || ch in '\u2000'..'\u200a' || ch in "\u0085\u00a0\u1680\u2028\u2029\u202f\u205f\u3000"
        fun normalize(s: String) = s.filterNot { it in remove }.lowercase(Locale.ROOT)
    }
}
internal data class ClassicHallucinationRule(val pattern: String, val category: String, val confidence: Double, val replacement: String)
