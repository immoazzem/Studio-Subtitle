package com.studiosubtitle

import java.util.Base64
import org.junit.Assert.*
import org.junit.Test

class CrispExactLoneCueTest {
    @Test fun matchesPinnedWholeCueDecisionsWithoutChangingKeptRows() {
        val ordinary = listOf(NativeRecipe.WhisperTurbo, NativeRecipe.WhisperLarge, NativeRecipe.Kotoba)
        val excluded = listOf(NativeRecipe.AnimeWhisper, NativeRecipe.ChronosAnime, NativeRecipe.ChronosQwen)
        var count = 0
        var dropped = 0
        requireNotNull(javaClass.getResourceAsStream("/crisp-lone-cues.tsv")).bufferedReader().useLines { lines ->
            for (line in lines.filterNot { it.isBlank() || it.startsWith("#") }) {
                val (verdict, data) = line.split('\t')
                val label = Base64.getDecoder().decode(data).toString(Charsets.UTF_8)
                val original = Cue(50, 600, label, "00027")
                val rows = listOf(original)
                val expected = when (verdict) {
                    "drop" -> { dropped++; emptyList() }
                    "keep" -> rows
                    else -> error("Unknown reference verdict")
                }
                for (recipe in ordinary) {
                    assertEquals("lone reference case $count / $recipe: $label", expected,
                        crispOrdinaryNonverbal(recipe, rows))
                }
                for (recipe in excluded) {
                    assertEquals("excluded row $count / $recipe", rows,
                        crispOrdinaryNonverbal(recipe, rows) { error("Unexpected filter on $recipe") })
                }
                assertEquals(listOf(original), rows)
                count++
            }
        }
        assertTrue(count >= 8 && dropped in 1 until count)
        println("Compared $count exact nonverbal cues ($dropped dropped) for 3 ordinary and 3 excluded recipes.")
    }
}
