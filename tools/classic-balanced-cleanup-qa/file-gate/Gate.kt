package studio.cleanup.oracle

/** Pinned default-strict Japanese file gate. No relaxed override or desktop IO side effects. */
internal object ClassicNonlinguisticGate {
    enum class Decision { KEEP, DROP_EMPTY, DROP_SOUND }
    private val kana = ClassicGateTables.sound.toSet()
    private val punctuation = ClassicGateTables.punctuation.toSet()
    private val singleParticles = ClassicGateTables.singleParticles.toSet()
    private val haFollowers = "ぁあぃいぅうぇえぉおーっはひふへほ".toSet()

    private fun ws(c: Char): Boolean = c in '\u0009'..'\u000d' || c in '\u001c'..'\u0020' ||
        c == '\u0085' || c == '\u00a0' || c == '\u1680' || c in '\u2000'..'\u200a' ||
        c == '\u2028' || c == '\u2029' || c == '\u202f' || c == '\u205f' || c == '\u3000'
    private fun separator(c: Char) = c in '\u000a'..'\u000d' || c in '\u001c'..'\u001e' ||
        c == '\u0085' || c == '\u2028' || c == '\u2029'
    private fun hasKana(s: String) = s.any { it in '\u3040'..'\u309f' || it in '\u30a0'..'\u30ff' }
    private fun hasKanji(s: String) = s.any { it in '\u4e00'..'\u9fff' || it in '\u3400'..'\u4dbf' || it in '\uf900'..'\ufaff' }

    private fun hasEvidence(line: String): Boolean {
        if (hasKanji(line) || ClassicGateTables.evidence.any { it in line }) return true
        var firstKata = '\u0000'
        for ((i, c) in line.withIndex()) {
            val next = line.getOrNull(i + 1)
            if (c == 'は' && (if (next != null) next !in haFollowers && next !in punctuation
                    else i > 0 && line[i - 1] !in kana && line[i - 1] !in punctuation)) return true
            if (c in singleParticles || c == '?' || c == '？') return true
            if (c in "よねさわ" && (next == null || next in "、。！？…" || ws(next))) return true
            if (c in 'ァ'..'ヶ') {
                if (firstKata == '\u0000') firstKata = c else if (firstKata != c) return true
            }
        }
        return false
    }

    fun decide(text: String): Decision {
        if (text.all(::ws)) return Decision.DROP_EMPTY
        var found = false
        var begin = 0
        for (i in 0..text.length) {
            if (i != text.length && !separator(text[i])) continue
            val line = text.substring(begin, i).trim(::ws)
            begin = i + 1
            if (!hasKana(line)) continue
            found = true
            if (hasEvidence(line) || line.any { it !in kana && it !in punctuation }) return Decision.KEEP
        }
        return if (found) Decision.DROP_SOUND else Decision.KEEP
    }
}

