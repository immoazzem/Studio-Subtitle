package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CancellationException

class StudioClassicFasterPlanTest {
    private fun frames(samples: Long, high: (Int) -> Boolean) =
        FloatArray((samples / 512 + 1).toInt()) { if (high(it)) .9f else .05f }

    private fun run(samples: Long, p: FloatArray, group: Int = 37) =
        StudioClassicFasterPlan.scan(samples, { feed ->
            var i = 0
            while (i < p.size) {
                val n = minOf(p.size - i, group)
                feed(i.toLong(), p.copyOfRange(i,i+n))
                i += n
            }
        })

    @Test fun tiedToPinnedWholeFileBatchedInputNotBalancedVad() {
        // Two distant speech islands; 400 ms pad is not the Balanced route's 100 ms.
        val n = 512L * 250
        val p = frames(n) { it in 20..39 || it in 110..139 }
        val out = run(n, p)
        assertEquals(1, out.windows.size)
        val ranges = out.windows.single().ranges
        assertEquals(listOf(3840L to 26880L, 49920L to 78080L), ranges.map { it.start to it.end })
        assertEquals(51200L, out.retainedSamples)
        assertEquals(out, run(n, p, 1))
    }

    @Test fun realBoundaryAndPcmOrderAcrossRollover() {
        // Exactly 30 s fits, including two separated source ranges. One more sample starts a new window.
        val s = { a: Long, b: Long -> StudioSileroV6Spans.Span(a,b) }
        val p = StudioClassicFasterPlan.pack(800_000, listOf(s(0,250000),s(290000,520000),s(600000,600001)))
        assertEquals(listOf(0L,480000L), p.windows.map { it.offsetSamples })
        assertEquals(listOf(480000,1), p.windows.map { it.sampleCount })
        val pcm = p.windows.first().materialize({ at, count -> FloatArray(count) { (at+it).toFloat() } })
        assertEquals(249999f, pcm[249999], 0f)
        assertEquals(290000f, pcm[250000], 0f)
        assertEquals(519999f, pcm.last(), 0f)
        assertEquals(600000f, p.windows.last().materialize({ at,_ -> floatArrayOf(at.toFloat()) }).single(), 0f)
    }

    @Test fun batchGroupsNeverExceedEightAndNoWindowsAreDropped() {
        val n = 9*480000L
        val ranges = (0..8).map { StudioSileroV6Spans.Span(it*480000L,(it+1)*480000L) }
        val p = StudioClassicFasterPlan.pack(n,ranges)
        assertEquals(listOf(8,1),p.batches.map { it.size })
        assertEquals(n,p.retainedSamples)
        assertEquals(ranges, p.batches.flatten().flatMap { it.ranges })
    }

    @Test fun silenceIsNoInferenceAndInvalidInputStopsBeforeModelWork() {
        val n=16000L
        val p = run(n, frames(n) { false })
        assertEquals(0,p.batches.size)
        assertEquals(0L,p.retainedSamples)
        var calls=0
        assertThrows(IllegalArgumentException::class.java) {
            StudioClassicFasterPlan.scan(1_920_001, { calls++ })
        }
        assertEquals(0,calls)
        assertThrows(IllegalStateException::class.java) { StudioClassicFasterPlan.scan(n, { it(0,floatArrayOf(.9f)) }) }
        assertThrows(IllegalStateException::class.java) { StudioClassicFasterPlan.scan(n, { it(1,floatArrayOf(.9f)) }) }
        assertThrows(IllegalArgumentException::class.java) {
            StudioClassicFasterPlan.pack(800000,listOf(StudioSileroV6Spans.Span(0,480001)))
        }
        assertThrows(IllegalArgumentException::class.java) {
            StudioClassicFasterPlan.pack(60,listOf(StudioSileroV6Spans.Span(10,30),StudioSileroV6Spans.Span(25,40)))
        }
    }

    @Test fun failedSourceReadAndCancellationNeverPublishAPartialPlan() {
        val n=16000L
        val p=run(n, frames(n) { true })
        val w=p.windows.single()
        assertThrows(IllegalStateException::class.java) { w.materialize({ _, count -> FloatArray(count-1) }) }
        assertThrows(CancellationException::class.java) { w.materialize({ _,_ -> fail("read after cancellation"); FloatArray(0) }) { throw CancellationException() } }
        var scans=0
        assertThrows(CancellationException::class.java) {
            StudioClassicFasterPlan.scan(n, { scans++ }, { throw CancellationException() })
        }
        assertEquals(0,scans)
    }
    @Test fun inputsMatchPinnedUpstreamPcmOracle() {
        val stream = requireNotNull(javaClass.getResourceAsStream("/classic-faster-input-plan.tsv"))
        val cases = stream.bufferedReader().use { it.readLines().filterNot { row -> row.startsWith("#") } }
        assertEquals(53, cases.size)
        for (row in cases) {
            val (name, sampleText, encoded, expected) = row.split('|')
            val n = sampleText.toLong()
            val ps = FloatArray((n/512+1).toInt())
            var pos = 0
            for (r in encoded.split(',')) {
                val (count, value) = r.split(':')
                val end = pos + count.toInt()
                java.util.Arrays.fill(ps, pos, end, value.toFloat())
                pos = end
            }
            assertEquals(name, ps.size, pos)
            val seen = run(n,ps).windows.joinToString(",") { w ->
                val crc = java.util.zip.CRC32()
                for (f in w.materialize({ at,count -> FloatArray(count) { (at+it).toFloat() } })) {
                    val b = f.toRawBits()
                    for (shift in 0..24 step 8) crc.update((b ushr shift) and 255)
                }
                "${w.offsetSamples}:${w.sampleCount}:" + crc.value.toString(16).padStart(8,'0')
            }
            assertEquals(name, expected, seen)
        }
    }
}
