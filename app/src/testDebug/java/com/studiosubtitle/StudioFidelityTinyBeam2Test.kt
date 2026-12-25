package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioFidelityTinyBeam2Test {
    private val p=StudioFidelityTinyPolicy
    private fun row(vararg v:Pair<Int,Float>)=FloatArray(p.vocab){Float.NEGATIVE_INFINITY}.also { a->v.forEach { a[it.first]=it.second } }
    private val t=p.firstTimestamp
    private fun start(s:StudioFidelityTinyBeam2) {
        val r=row(t to 5f,t+1 to 1f,t+2 to -1f, t+3 to -2f)
        val frame=s.advance(listOf(r,r))
        assertEquals(listOf(listOf(t),listOf(t+1)),frame.live.map{it.ids})
        // Python dict keeps first insertion position but the *last* duplicate supplies the source index.
        assertEquals(listOf(1,1),frame.sources)
        assertTrue(frame.finished.isEmpty())
    }
    @Test fun fusedAdvSimdRoundingOnPreApi33IsNotDoubleRounding() {
        val a=1.5f; val b=Float.fromBits(0x3f800001); val tiny=Math.scalb(1f,-70)
        val atMidpoint=(a.toDouble()*b).toFloat()
        val lo=Math.nextAfter(atMidpoint,Double.NEGATIVE_INFINITY)
        assertEquals(lo.toRawBits(),StudioFidelityArmLogSoftmax.fma(a,b,-tiny).toRawBits())
        assertEquals(atMidpoint.toRawBits(),StudioFidelityArmLogSoftmax.fma(a,b,tiny).toRawBits())
        assertEquals((-lo).toRawBits(),StudioFidelityArmLogSoftmax.fma(-a,b,tiny).toRawBits())
        assertEquals((-atMidpoint).toRawBits(),StudioFidelityArmLogSoftmax.fma(-a,b,-tiny).toRawBits())
    }
    @Test fun duplicatePrefillsAndPrematureThirdPlaceEot() {
        val b=StudioFidelityTinyBeam2(1.0);start(b)
        // EOT is below two active sequences: upstream stops scanning, so it must NOT become finished.
        val f=b.advance(listOf(row(40 to 6f,41 to 5f,p.eot to 4f,42 to 1f),
            row(43 to 3f,44 to 2f,45 to 1f,46 to 0f)))
        assertTrue(f.finished.isEmpty());assertFalse(f.complete)
        assertEquals(listOf(0,0),f.sources)
        assertEquals(listOf(listOf(t,40),listOf(t,41)),f.live.map{it.ids})
    }
    @Test fun finishedHistoryAndLengthNormalizedSelection() {
        val b=StudioFidelityTinyBeam2(1.2);start(b)
        // First collect one natural two-token candidate (the EOT is not part of its text/length).
        val f=b.advance(listOf(row(p.eot to 3f,40 to 2.9f,41 to 2.8f,42 to -1f),
            row(50 to 1f,51 to 0f,52 to -1f,53 to -2f)))
        assertEquals(listOf(listOf(t)),f.finished.map{it.ids})
        assertFalse(f.complete)
        // First undiscounted score is highest, second completed path wins after length normalization.
        val g=b.advance(listOf(row(p.eot to 10f,60 to 1f,61 to 0f,62 to -1f),
            row(70 to 3f,71 to 2f,72 to 1f,73 to -1f)))
        assertTrue(g.complete)
        val out=b.finalizeSearch()
        assertEquals(listOf(listOf(t),listOf(t,40)),out.candidates.map{it.ids})
        assertEquals(1,out.winner)
        assertEquals(out.candidates[1].sum.toDouble()/3.0,out.avgLogprob,0.0)
    }
    @Test fun fallbackAppendsUnfinishedWithoutChargingSyntheticEot() {
        val b=StudioFidelityTinyBeam2(1.0);start(b)
        val f=b.advance(listOf(row(p.eot to 5f,3 to 4f,4 to 3f,5 to 1f),
            row(6 to 4f,7 to 3f,8 to 2f,9 to 1f)))
        val out=b.finalizeSearch()
        assertEquals(listOf(f.finished.single(), f.live.first()),out.candidates)
        assertEquals(1,out.padded)
        assertFalse(out.candidates.any{p.eot in it.ids})
    }
    @Test fun distinctRawLogitsMayTieOnlyAfterFp32Normalization() {
        // torch 2.11 CPU log_softmax([1,0,-1e-8,-2e-8]) makes the latter three equal.
        // Its topk indices aren't a stable raw-logit ordering; this QA runtime must refuse.
        val r=row(31 to 1f,32 to 0f,33 to -1e-8f,34 to -2e-8f)
        val b=StudioFidelityTinyBeam2(1.0)
        assertTrue(runCatching{b.advance(listOf(r,r))}.isFailure)
    }
    @Test fun rejectsUnsupportedPatienceAmbiguousTiesAndMalformedRows() {
        assertTrue(runCatching{StudioFidelityTinyBeam2(2.0)}.isFailure)
        val b=StudioFidelityTinyBeam2(1.0)
        assertTrue(runCatching{b.finalizeSearch()}.isFailure)
        val tied=row(1 to 5f,2 to 4f,3 to 3f,4 to 3f)
        assertTrue(runCatching{b.advance(listOf(tied,tied))}.isFailure)
        val bad=row(1 to 1f,2 to 0f,3 to -1f,4 to Float.NaN)
        assertTrue(runCatching{b.advance(listOf(bad,bad))}.isFailure)
        val few=row(1 to 1f,2 to 0f)
        assertTrue(runCatching{b.advance(listOf(few,few))}.isFailure)
    }
}
