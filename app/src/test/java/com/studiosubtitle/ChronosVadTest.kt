package com.studiosubtitle

import com.studiosubtitle.ChronosVad.Generator.ANIME
import com.studiosubtitle.ChronosVad.Generator.QWEN
import com.studiosubtitle.ChronosVad.Sensitivity.AGGRESSIVE
import com.studiosubtitle.ChronosVad.Sensitivity.BALANCED
import com.studiosubtitle.ChronosVad.Sensitivity.CONSERVATIVE
import org.junit.Assert.assertEquals
import org.junit.Test

class ChronosVadTest {
    private fun z(n: Int) = FloatArray(n)
    private fun s(n: Int) = FloatArray(n) { 1f }
    private fun span(a: Long, b: Long) = SampleSpan(a, b)
    private fun groups(
        p: FloatArray,
        g: ChronosVad.Generator = ANIME,
        s: ChronosVad.Sensitivity = BALANCED,
        total: Long = p.size * 160L,
    ) = ChronosVad.groups(p, total, g, s)

    // Golden sample spans generated from FireRed's Python postprocessor at c30ec49e
    // followed by v1.10.4's asymmetric padding and grouping.
    @Test fun silenceAndSensitivity() {
        assertEquals(emptyList<SampleSpan>(), groups(z(200)))
        val p = z(50) + s(17) + z(80)
        assertEquals(emptyList<SampleSpan>(), groups(p, ANIME, CONSERVATIVE))
        assertEquals(emptyList<SampleSpan>(), groups(p))
        assertEquals(listOf(span(6560, 15200)), groups(p, ANIME, AGGRESSIVE))
        assertEquals(listOf(span(5760, 15200)), groups(p, QWEN, AGGRESSIVE))
    }

    @Test fun smoothingAndShortSilenceBridge() {
        val p = z(50) + s(60) + z(5) + s(60) + z(150)
        assertEquals(listOf(span(6720, 36320)), groups(p, ANIME, CONSERVATIVE))
        assertEquals(listOf(span(6560, 34080)), groups(p))
        assertEquals(listOf(span(6560, 32480)), groups(p, ANIME, AGGRESSIVE))
        assertEquals(listOf(span(5760, 33280)), groups(p, QWEN))
    }

    @Test fun differentPipelineGrouping() {
        val p = z(50) + s(60) + z(80) + s(60) + z(120)
        assertEquals(listOf(span(6560, 46080)), groups(p))
        assertEquals(listOf(span(5760, 22880), span(28160, 45280)), groups(p, QWEN))
    }

    @Test fun forceSplitAtRawValleyAndKeepAdjacencyWithoutOverlap() {
        val p = s(340) + FloatArray(4) { .2f } + s(410) + z(40)
        assertEquals(listOf(span(0, 88960), span(88960, 126720)), groups(p))
        assertEquals(listOf(span(0, 56000), span(56000, 88160), span(88160, 125920)), groups(p, QWEN))
    }

    @Test fun eofClampsAndVeryShortModelFramesAreCut() {
        val p = z(50) + s(75)
        assertEquals(listOf(span(6560, 20000)), groups(p))
        assertEquals(listOf(span(6560, 19977)), groups(p, total = 19977))
        assertEquals(emptyList<SampleSpan>(), groups(s(16), ANIME, AGGRESSIVE, 2550))
    }
}
