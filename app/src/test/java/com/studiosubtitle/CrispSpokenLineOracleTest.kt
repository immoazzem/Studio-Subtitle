package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Test

/** Checked against unmodified WhisperJAV's Python byte adapter and marks-only tokens_rule in public QA. */
class CrispSpokenLineOracleTest {
    private data class Row(val a: Long, val b: Long, val body: ByteArray, val tokens: MutableList<Row> = mutableListOf())
    private data class Case(val name: String, val a: Long, val b: Long, val segs: MutableList<Row> = mutableListOf(),
        val expected: MutableList<Cue> = mutableListOf())

    @Test fun ordinaryWhisperRowsKeepSpokenTimingAndMarkOwnership() {
        val cases = mutableListOf<Case>()
        requireNotNull(javaClass.getResource("/crisp-spoken-lines.tsv")).readText().lineSequence()
            .filter { it.isNotEmpty() && !it.startsWith("#") }.forEach {
                val (kind,a,b,val4) = it.split('\t', limit = 4)
                val text = val4.replace("\\n","\n")
                when(kind) {
                    "C" -> cases += Case(a,b.toLong(),text.toLong())
                    "S" -> cases.last().segs += Row(a.toLong(),b.toLong(),text.toByteArray())
                    "T","B" -> cases.last().segs.last().tokens += Row(a.toLong(),b.toLong(),
                        if (kind=="B") text.chunked(2).map { h -> h.toInt(16).toByte() }.toByteArray() else text.toByteArray())
                    "E" -> cases.last().expected += Cue(a.toLong(),b.toLong(),text)
                    else -> error(kind)
                }
            }
        check(cases.isNotEmpty())
        for (c in cases) {
            val buf = ByteBuffer.allocate(32768).order(ByteOrder.LITTLE_ENDIAN)
            fun put(r: Row) { buf.putLong(r.a).putLong(r.b).putInt(r.body.size).put(r.body) }
            buf.putInt(c.segs.size)
            for (s in c.segs) {
                put(s); buf.putInt(s.tokens.size); s.tokens.forEach(::put)
            }
            assertEquals(c.name, c.expected, nativeCues(buf.array().copyOf(buf.position()),c.a,c.b))
        }
        println("Compared native JNI packet outputs against pinned reference: ${cases.size} groups / ${cases.sumOf { it.expected.size }} cues")
    }
}
