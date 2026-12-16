package com.studiosubtitle

import studio.cleanup.oracle.ClassicNonlinguisticGate

/** Test-only live stage orchestration. Inject version-pinned word transformations. */
internal object ClassicCleanupStages {
    private fun pySpace(c: Char): Boolean = c in '\u0009'..'\u000d' || c in '\u001c'..'\u0020' ||
        c == '\u0085' || c == '\u00a0' || c == '\u1680' || c in '\u2000'..'\u200a' ||
        c == '\u2028' || c == '\u2029' || c == '\u202f' || c == '\u205f' || c == '\u3000'
    private val linguistic = Regex("[\\u3041-\\u3096\\u309D-\\u309F\\u30A1-\\u30FA\\u30FC-\\u30FF\\u4E00-\\u9FFF\\uFF10-\\uFF19\\uFF21-\\uFF3A\\uFF41-\\uFF5AA-Za-z0-9\\uAC00-\\uD7AF\\u1100-\\u11FF\\u3130-\\u318F\\u0400-\\u04FF\\u0370-\\u03FF\\u0600-\\u06FF\\u0590-\\u05FF\\u0E00-\\u0E7F\\u0900-\\u097F\\u00C0-\\u024F]")
    fun hasLinguisticContent(text: String) = linguistic.containsMatchIn(text)
    fun dedup(input: List<ClassicTimingStage.Row>): List<ClassicTimingStage.Row> {
        val result = mutableListOf<ClassicTimingStage.Row>()
        var i = 0
        while (i < input.size) {
            val first = input[i]
            val text = first.text.trim(::pySpace)
            var j = i + 1
            while (j < input.size) {
                val gap = input[j].start - input[j - 1].end
                if (gap !in 0L until 600L || input[j].text.trim(::pySpace) != text) break
                j++
            }
            if (j - i >= 3) {
                result += first.copy(end = input[j - 1].end, position = "")
                i = j
            } else {
                result += first
                i++
            }
        }
        return result
    }

    fun clean(original: List<ClassicTimingStage.Row>, hallucination: (String) -> String,
              repetition: (String) -> String): List<ClassicTimingStage.Row> {
        val candidates = dedup(original).mapNotNull { row ->
            var text = hallucination(row.text)
            if (text.any { !pySpace(it) }) text = repetition(text)
            if (!hasLinguisticContent(text) || ClassicCpsStage.drop(text, row.end-row.start)!=null) null
            else row.copy(text=text)
        }
        // Original indices map timing decisions; preserve raw text/position for comparisons.
        return ClassicTimingStage.adjust(original, candidates).rows
            .filter { ClassicNonlinguisticGate.decide(it.text) == ClassicNonlinguisticGate.Decision.KEEP }
            .mapIndexed { i, row -> row.copy(index=i+1) }
    }
}
