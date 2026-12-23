package com.studiosubtitle

/** Pinned Faster-Whisper punctuation merge, ed9a06cd transcribe.py:1910.
 * Empty slots retain their original timing/confidence for subsequent smoothing.
 */
internal object StudioClassicBalancedPunctuation {
    const val PREPENDED = "\"'“¿([{-"
    const val APPENDED = "\"'.。,，!！?？:：”)]}、"
    private fun pyWhitespace(c: Char): Boolean = c in '\u0009'..'\u000D' ||
        c in '\u001C'..'\u0020' || c == '\u0085' || c == '\u00A0' || c == '\u1680' ||
        c in '\u2000'..'\u200A' || c == '\u2028' || c == '\u2029' || c == '\u202F' ||
        c == '\u205F' || c == '\u3000'
    fun merge(words: List<StudioClassicBalancedWords.Word>, prepended: String = PREPENDED,
              appended: String = APPENDED, checkCancelled: () -> Unit = {}): List<StudioClassicBalancedWords.Word> {
        checkCancelled()
        val out = words.toMutableList()
        var j = out.lastIndex
        for (i in out.size-2 downTo 0) {
            checkCancelled()
            val prev = out[i]; val next = out[j]
            if (prev.text.startsWith(" ") && prepended.contains(prev.text.trim(::pyWhitespace))) {
                out[j] = next.copy(text = prev.text + next.text, ids = prev.ids + next.ids)
                out[i] = prev.copy(text = "", ids = emptyList())
            } else j = i
        }
        var i = 0
        for (k in 1 until out.size) {
            checkCancelled()
            val prev = out[i]; val next = out[k]
            if (!prev.text.endsWith(" ") && appended.contains(next.text)) {
                out[i] = prev.copy(text = prev.text + next.text, ids = prev.ids + next.ids)
                out[k] = next.copy(text = "", ids = emptyList())
            } else i = k
        }
        return out.toList()
    }
}
