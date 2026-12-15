package com.studiosubtitle

// Port of WhisperJAV 18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c,
// whisperjav/modules/subtitle_pipeline/cleaners/{anime_whisper,nonverbal_line_filter,nonlinguistic_utterance_filter}.py.
private const val animeSentenceEndings = "。、!?…！？♪～"
private const val animeDots = "…‥.．"
private const val animeNoise = animeDots + "?!？！ 」』)）]"
private val animeRepeatedPhrase = Regex("""(?d)(.{2,20}?)\1{2,}""")

// Only the literal upstream punctuation set, not all Unicode punctuation.
// In particular, ー and ～ are not in it, while 〜 is.
private const val nonverbalPunctuation =
    " \t　、。，．,.!?！？…‥・~〜「」『』【】()（）<>〈〉《》\"'“”‘’«»─—–-:;：；♪♡♥★☆●○◎*＊\r\n"
private val nonverbalTokens = setOf("つ", "ふ", "ふっ", "切", "は", "え", "あ", "ん", "はい", "うん")

// Kotlin/JVM's whitespace predicate lacks Python's NEL (U+0085).
private fun Char.isChronosWhitespace(): Boolean = isWhitespace() || this == '\u0085'

/** Call on a complete cue, not line-by-line: dialogue in a mixed cue keeps the entire cue. */
internal fun shouldDropChronosNonverbal(text: String): Boolean {
    val token = text.trim { it.isChronosWhitespace() }.filterNot { it in nonverbalPunctuation }
    return token.isEmpty() || token in nonverbalTokens
}

/**
 * Clean a copy of a model segment; an empty result signals a drop. The caller owns raw output.
 * Use dropNonverbal=false for the upstream segment stage and shouldDropChronosNonverbal
 * separately if filtering completed cues after alignment (upstream Phase 8).
 */
internal fun cleanChronosAnime(text: String, dropNonverbal: Boolean = true): String {
    val trimmed = text.trim { it.isChronosWhitespace() }
    if (trimmed.isEmpty()) return ""
    if (trimmed.any { it in animeDots } && trimmed.all { it in animeNoise || it.isChronosWhitespace() }) return ""
    val reduced = animeRepeatedPhrase.replace(trimmed) { it.groupValues[1] }
    val cleaned = if (reduced.last() in animeSentenceEndings) reduced else reduced + "。"
    return if (dropNonverbal && shouldDropChronosNonverbal(cleaned)) "" else cleaned
}
