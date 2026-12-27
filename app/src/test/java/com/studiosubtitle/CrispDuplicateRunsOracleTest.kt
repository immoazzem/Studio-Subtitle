package com.studiosubtitle

import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Test

class CrispDuplicateRunsOracleTest {
    @Test fun sequentialRunPrimitivesMatchWhisperJav() {
        val resource = requireNotNull(javaClass.getResourceAsStream("/crisp-duplicate-runs.tsv"))
        var name = ""
        val input = mutableListOf<Cue>()
        val expected = mutableListOf<Cue>()
        var cases = 0
        var originalLines = 0
        var keptLines = 0
        fun compare() {
            if (name.isEmpty()) return
            val classic = input.mapIndexed { i,c -> ClassicTimingStage.Row(i+1,c.startMs,c.endMs,c.text,"") }
            val result = ClassicCleanupStages.dedup(classic).map { Cue(it.start,it.end,it.text) }
            assertEquals("Classic regression: $name",expected,result)
            for (recipe in listOf(NativeRecipe.WhisperTurbo,NativeRecipe.WhisperLarge,NativeRecipe.Kotoba))
                assertEquals("pinned ordinary duplicate stage: $recipe / $name",expected,crispSequentialDuplicates(recipe,input))
            for (recipe in listOf(NativeRecipe.AnimeWhisper,NativeRecipe.ChronosAnime,NativeRecipe.ChronosQwen))
                assertEquals("excluded row: $recipe / $name",input,crispSequentialDuplicates(recipe,input))
            cases++
            originalLines += input.size
            keptLines += expected.size
            input.clear(); expected.clear()
        }
        resource.bufferedReader().useLines { lines ->
            lines.filter { it.isNotBlank() && !it.startsWith("#") }.forEach { line ->
                val cols = line.split('\t')
                if (cols[0] == "C") { compare(); name = cols[1] }
                else {
                    require(cols.size == 4 && cols[0] in setOf("I","E"))
                    val text = String(Base64.getDecoder().decode(cols[3]),Charsets.UTF_8)
                    (if (cols[0] == "I") input else expected).add(Cue(cols[1].toLong(),cols[2].toLong(),text))
                }
            }
        }
        compare()
        require(cases >= 8)
        println("Compared pinned duplicate runs: $cases sequences / $originalLines input cues / $keptLines output cues.")
    }
}
