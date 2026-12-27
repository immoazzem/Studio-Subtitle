package com.studiosubtitle

import java.util.Base64
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class CrispWithinCueRepetitionTest {
    private val ordinary = listOf(NativeRecipe.WhisperTurbo,NativeRecipe.WhisperLarge,NativeRecipe.Kotoba)
    private val excluded = listOf(NativeRecipe.AnimeWhisper,NativeRecipe.ChronosAnime,NativeRecipe.ChronosQwen)

    @Test fun comparesPinnedContentAndKeepsCueIdentity() {
        val input = requireNotNull(javaClass.getResourceAsStream("/crisp-within-repetition.tsv"))
        fun decode(s: String) = Base64.getDecoder().decode(s).toString(Charsets.UTF_8)
        var count = 0
        input.bufferedReader().useLines { lines ->
            for (line in lines.filter { it.isNotBlank() && !it.startsWith("#") }) {
                val cells = line.split('\t')
                require(cells.size == 2)
                val original = Cue(100,500,decode(cells[0]),"00023")
                val expected = if (cells[1] == "-") emptyList() else listOf(original.copy(text=decode(cells[1])))
                for (recipe in ordinary)
                    assertEquals("reference $count ($recipe)",expected,crispOrdinaryDisplayContent(recipe,listOf(original)))
                for (recipe in excluded)
                    assertEquals("different pipeline $count ($recipe)",listOf(original),
                        crispOrdinaryDisplayContent(recipe,listOf(original)) { error("should not clean this row") })
                count++
            }
        }
        require(count>=4)
        println("Compared $count within-cue sequences across three ordinary recipes and three excluded recipes.")
    }

    @Test fun longUniqueTextIsNotClassicAndCleanupCanBeStopped() {
        val unique = (0 until 4097).joinToString("") { (0x4e00 + it).toChar().toString() }
        val input = listOf(Cue(13,9500,unique))
        assertEquals(input,crispOrdinaryDisplayContent(NativeRecipe.WhisperTurbo,input))
        // Classic's existing export has its own 200-character rule; the ordinary stage must not change it.
        assertEquals(unique.take(200),ClassicCuratedRepetition.clean(unique.take(230)).text)
        var checks=0
        try {
            crispOrdinaryDisplayContent(NativeRecipe.WhisperTurbo,input) {
                if (++checks == 4) throw CancellationException("stop")
            }
            fail("Stop must interrupt ordinary content cleanup")
        } catch (e: CancellationException) { assertEquals("stop",e.message) }
        assertEquals(4,checks)
    }
}
