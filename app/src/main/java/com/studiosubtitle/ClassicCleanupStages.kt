package com.studiosubtitle


/** Default strict offline WhisperJAV v1.10.4 Japanese cleanup. */
internal object ClassicCleanupStages {
    private fun pySpace(c: Char): Boolean = c in '\u0009'..'\u000d' || c in '\u001c'..'\u0020' ||
        c == '\u0085' || c == '\u00a0' || c == '\u1680' || c in '\u2000'..'\u200a' ||
        c == '\u2028' || c == '\u2029' || c == '\u202f' || c == '\u205f' || c == '\u3000'
    private val linguistic = Regex("[\\u3041-\\u3096\\u309D-\\u309F\\u30A1-\\u30FA\\u30FC-\\u30FF\\u4E00-\\u9FFF\\uFF10-\\uFF19\\uFF21-\\uFF3A\\uFF41-\\uFF5AA-Za-z0-9\\uAC00-\\uD7AF\\u1100-\\u11FF\\u3130-\\u318F\\u0400-\\u04FF\\u0370-\\u03FF\\u0600-\\u06FF\\u0590-\\u05FF\\u0E00-\\u0E7F\\u0900-\\u097F\\u00C0-\\u024F]")
    fun hasLinguisticContent(text: String) = linguistic.containsMatchIn(text)
    fun dedup(input: List<ClassicTimingStage.Row>): List<ClassicTimingStage.Row> =
        mergeSequentialDuplicates(input, { it.start }, { it.end }, { it.text }) { first, last ->
            first.copy(end = last.end, position = "")
        }

    /**
     * v1.10.4 shares just this stage between Classic and the ordinary CrispASR rows.
     * Keep the first original text; an overlap or a gap of exactly 600 ms breaks the run.
     */
    fun <T> mergeSequentialDuplicates(
        input: List<T>, start: (T) -> Long, end: (T) -> Long, text: (T) -> String, merge: (T, T) -> T,
    ): List<T> {
        if (input.size < 3) return input
        val result = ArrayList<T>(input.size)
        var i = 0
        while (i < input.size) {
            val first = input[i]
            val label = text(first).trim(::pySpace)
            var j = i + 1
            while (j < input.size) {
                val gap = start(input[j]) - end(input[j - 1])
                if (gap !in 0L until 600L || text(input[j]).trim(::pySpace) != label) break
                j++
            }
            if (j - i >= 3) {
                result += merge(first, input[j - 1])
                i = j
            } else {
                result += first
                i++
            }
        }
        return result
    }

    fun clean(original: List<ClassicTimingStage.Row>, hallucination: (String) -> String,
              repetition: (String) -> String, checkpoint: () -> Unit = {}): List<ClassicTimingStage.Row> {
        val candidates = dedup(original).mapNotNull { row ->
            checkpoint()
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
