package com.studiosubtitle

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class EnsembleMergeTest {
    private val a = Cue(0, 1000, "こんにちは")
    private val b = Cue(700, 1700, "ありがとう")
    private val c = Cue(2000, 2600, "また明日")
    private val d = Cue(698, 1698, "少し早い")

    private fun result(a: List<Cue>, b: List<Cue>, strategy: EnsembleMerge.Strategy) =
        EnsembleMerge.merge(a, b, strategy).cues

    @Test fun primaryModesFillOnlyGapsAndPreservePreference() {
        assertEquals(listOf(a, c), result(listOf(a), listOf(b,c), EnsembleMerge.Strategy.PASS1_PRIMARY))
        assertEquals(listOf(b, c), result(listOf(a,c), listOf(b), EnsembleMerge.Strategy.PASS2_PRIMARY))
        val touching = c.copy(startMs = 1000)
        assertEquals(listOf(a, touching), result(listOf(a), listOf(touching), EnsembleMerge.Strategy.PASS1_PRIMARY))
    }

    @Test fun overlapModesAllowExactlyThirtyPercentOfPrimary() {
        assertEquals(listOf(a,b,c), result(listOf(a), listOf(b,c), EnsembleMerge.Strategy.PASS1_OVERLAP))
        assertEquals(listOf(a,b,c), result(listOf(a,c), listOf(b), EnsembleMerge.Strategy.PASS2_OVERLAP))
        assertEquals(listOf(a), result(listOf(a), listOf(d), EnsembleMerge.Strategy.PASS1_OVERLAP))
        val short = b.copy(endMs = 1500)
        assertEquals(listOf(short), result(listOf(a), listOf(short), EnsembleMerge.Strategy.PASS2_OVERLAP))
    }

    @Test fun fullMergeSortsStablyAndDropsOnlyAdjacentEqualTrimmedText() {
        val copy = a.copy(text = "  ${a.text} ")
        val distant = a.copy(startMs = 8000, endMs = 8600)
        val merge = EnsembleMerge.merge(listOf(a, distant), listOf(copy, b), EnsembleMerge.Strategy.FULL)
        assertEquals(listOf(a,b,distant), merge.cues)
        assertEquals(1, merge.dedupRemoved)
        assertEquals(2, merge.pass1Count)
        assertEquals(2, merge.pass2Count)
    }

    @Test fun smartPrefersCoverageAndLongestPrefersText() {
        val narrow = Cue(300, 600, "短い")
        assertEquals(listOf(narrow), result(listOf(a), listOf(narrow), EnsembleMerge.Strategy.SMART))
        assertEquals(listOf(a), result(listOf(a), listOf(narrow), EnsembleMerge.Strategy.LONGEST))
    }

    @Test fun repetitiveUnicodeDoesNotWinLongestOrSmartTiebreak() {
        val repetition = a.copy(text = "𠮷".repeat(12))
        val meaningful = a.copy(text = "おはよう")
        for (strategy in listOf(EnsembleMerge.Strategy.SMART, EnsembleMerge.Strategy.LONGEST)) {
            assertEquals(listOf(meaningful), result(listOf(repetition), listOf(meaningful), strategy))
        }
    }

    @Test fun greedyMatchUsesASecondaryCueOnlyOnce() {
        val next = Cue(100, 1100, "追加")
        val third = Cue(8000, 9000, "後ほど")
        assertEquals(listOf(a,next,third), result(listOf(a,next), listOf(a,third), EnsembleMerge.Strategy.SMART))
    }

    @Test fun emptyPassAndInvalidIdBehaveLikeUpstream() {
        val reversed = listOf(c,a)
        assertEquals(reversed, result(emptyList(), reversed, EnsembleMerge.Strategy.SMART))
        assertThrows(IllegalArgumentException::class.java) { EnsembleMerge.Strategy.fromId("invented") }
        assertEquals(7, EnsembleMerge.Strategy.entries.size)
    }
}
