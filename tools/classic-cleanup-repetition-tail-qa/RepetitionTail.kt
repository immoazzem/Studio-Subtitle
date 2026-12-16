package com.studiosubtitle.classicqa

import java.util.Base64

/** Internal Balanced parity probe: runs ONLY after upstream curated repetition rules. */
object ClassicRepetitionTail {
    data class Change(val kind: String, val before: String, val after: String)
    data class Outcome(val text: String, val changes: List<Change>)

    fun clean(text: String, checkpoint: () -> Unit = {}): Outcome {
        require(text.codePointCount(0, text.length) <= 4096) { "Repetition parity probe input exceeds 4096 code points" }
        if (pythonTrim(text).isEmpty()) return Outcome(text, emptyList())
        val changes = mutableListOf<Change>()
        var current = text
        val untrimmed = current.codePoints().toArray()
        if (untrimmed.size > 40) {
            val repeated = dominant(untrimmed, checkpoint)
            if (repeated != null) {
                changes += Change("generic_repetition_safety_net", current, repeated)
                current = repeated
            }
        }
        if (current.codePointCount(0, current.length) > 200) {
            val prefix = current.substring(0, current.offsetByCodePoints(0, 200))
            val boundary = listOf('。','、').asSequence().map { prefix.lastIndexOf(it) }
                .firstOrNull { it >= 0 && prefix.codePointCount(0, it) >= 150 }
            val cut = if (boundary == null) prefix else prefix.substring(0, boundary)
            changes += Change("length_limit_truncation", current, cut)
            current = cut
        }
        return Outcome(pythonTrim(current), changes)
    }

    private fun dominant(s: IntArray, checkpoint: () -> Unit): String? {
        var bestCoverage = 0.0
        var bestStart = 0
        var bestSize = 0
        for (n in 2..minOf(50, s.size / 2)) {
            checkpoint()
            for (start in 0 until minOf(n, s.size - n + 1)) {
                var p = 0
                var count = 0
                while (p <= s.size - n) {
                    var j = 0
                    while (j < n && s[p + j] == s[start + j]) j++
                    if (j == n) {
                        count++
                        p += n
                    } else p++
                }
                val coverage = (count * n).toDouble() / s.size
                if (count >= 3 && coverage > bestCoverage) {
                    bestStart = start
                    bestSize = n
                    bestCoverage = coverage
                }
            }
        }
        if (bestSize == 0 || bestCoverage < 0.50) return null
        return pythonTrim(String(s, bestStart, bestSize).repeat(if (bestSize <= 5) 2 else 1))
    }

    private fun pythonTrim(s: String): String = s.trim { c ->
        val n = c.code
        n in 9..13 || n in 28..32 || n == 0x85 || n == 0xa0 || n == 0x1680 ||
            n in 0x2000..0x200a || n in 0x2028..0x2029 || n == 0x202f || n == 0x205f || n == 0x3000
    }
}

private fun enc(s: String) = Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
fun main(args: Array<String>) {
    check(args.isEmpty())
    check(runCatching { ClassicRepetitionTail.clean("あ".repeat(4097)) }.exceptionOrNull() is IllegalArgumentException)
    val cancel = IllegalStateException("cancel checkpoint")
    check(runCatching { ClassicRepetitionTail.clean("あ".repeat(41)) { throw cancel } }.exceptionOrNull() === cancel)
    generateSequence(::readLine).forEach { line ->
        val value = Base64.getDecoder().decode(line).toString(Charsets.UTF_8)
        val out = ClassicRepetitionTail.clean(value)
        println((listOf(enc(out.text)) + out.changes.flatMap { listOf(it.kind, enc(it.before), enc(it.after)) }).joinToString("|"))
    }
}
