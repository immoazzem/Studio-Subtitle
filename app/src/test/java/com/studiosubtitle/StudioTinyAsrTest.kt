package com.studiosubtitle

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import org.junit.Assert.*
import org.junit.Test

class StudioTinyAsrTest {
    private fun word(s: String, a: Double, b: Double, join: Boolean = false) =
        StudioTinyAsrTiming.Word(s, a, b, join)

    @Test fun joinsJapaneseUnitsAndUsesActualWordEndpoints() {
        val words = listOf(word("今日", .2, .52), word("は", .52, .65, true),
            word("晴れ。", .65, 1.0, true), word("明日", 1.4, 1.8), word("も。", 1.8, 2.1, true))
        val timing = StudioTinyAsrTiming(3_000L)
        assertEquals(listOf(Cue(200, 1000, "今日は晴れ。"), Cue(1400, 2100, "明日も。")),
            timing.piece(words))
        assertTrue(Subtitle.srt(timing.piece(emptyList())).isBlank())
    }

    @Test fun preservesUpstreamNonJoinedWordsAndUnicode() {
        val timing = StudioTinyAsrTiming(3_000L)
        assertEquals(listOf(Cue(100, 900, "USB 接続𠮷。")), timing.piece(
            listOf(word("USB", .1, .4), word("接続", .4, .6), word("𠮷。", .6, .9, true))))
    }

    @Test fun clampsOnlyTheFinalPaddedFrameAndNeverInventsDuration() {
        val timing = StudioTinyAsrTiming(1001L)
        assertEquals(listOf(Cue(900, 1001, "終了。")), timing.piece(listOf(word("終了。", .90, 1.04))))
        assertTrue(timing.piece(listOf(word("。", 1.04, 1.08))).isEmpty())
    }

    @Test fun rejectsNegativeNonfiniteBackwardsAndFarOutOfBoundsTimes() {
        for (w in listOf(word("不正", -.01, .3), word("不正", .1, Double.NaN),
            word("不正", .5, .49), word("不正", 1.0, 2.0))) {
            assertThrows(IllegalArgumentException::class.java) { StudioTinyAsrTiming(1000).piece(listOf(w)) }
        }
        val timing = StudioTinyAsrTiming(2000)
        timing.piece(listOf(word("最初。", .1, .8)))
        assertThrows(IllegalArgumentException::class.java) { timing.piece(listOf(word("後", .7, .9))) }
    }

    @Test fun splitsAtLongSilenceAndLongCueBoundariesWithoutOverlaps() {
        val t = StudioTinyAsrTiming(20_000)
        val words = listOf(word("A", 0.0, .5), word("B", 2.0, 2.5), word("C", 2.5, 5.0),
            word("D", 5.0, 8.0), word("E", 8.0, 9.0))
        val cues = t.piece(words)
        assertEquals(listOf("A", "B C", "D E"), cues.map { it.text })
        assertTrue(cues.zipWithNext().all { (a,b) -> a.endMs <= b.startMs })
        assertEquals(9000L, cues.last().endMs)
    }

    private fun sha(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }
    private fun withFiles(action: (File, File, ByteArray, ByteArray) -> Unit) {
        val dir = Files.createTempDirectory("tinyasr-pack-test").toFile()
        try {
            val src = File(dir,"model.gz")
            val raw = ByteArray(1_048_577) { (it * 11).toByte() }
            GZIPOutputStream(src.outputStream()).use { it.write(raw) }
            action(src, File(dir,"raw.model"), src.readBytes(), raw)
        } finally { dir.deleteRecursively() }
    }
    @Test fun unpackChecksBothPinsAndNeverModifiesCompressedOriginal() = withFiles { src,out,packed,raw ->
        StudioTinyAsrPacking.unpack(src,out, packed.size.toLong(),sha(packed),raw.size.toLong(),sha(raw),{})
        assertArrayEquals(raw,out.readBytes())
        assertArrayEquals(packed,src.readBytes())
    }
    @Test fun unpackRefusesChangedCompressedAndRawPinsAndExistingTarget() = withFiles { src,out,packed,raw ->
        val bad = "0".repeat(64)
        assertThrows(IOException::class.java) {
            StudioTinyAsrPacking.unpack(src,out,packed.size.toLong(),bad,raw.size.toLong(),sha(raw),{})
        }
        assertFalse(out.exists())
        assertThrows(IOException::class.java) {
            StudioTinyAsrPacking.unpack(src,out,packed.size.toLong(),sha(packed),raw.size.toLong(),bad,{})
        }
        assertFalse(out.exists())
        out.writeText("existing")
        assertThrows(IOException::class.java) {
            StudioTinyAsrPacking.unpack(src,out,packed.size.toLong(),sha(packed),raw.size.toLong(),sha(raw),{})
        }
        assertEquals("existing",out.readText())
        assertArrayEquals(packed,src.readBytes())
    }
    @Test fun unpackNeverExceedsRawBudgetAndCancellationDoesNotPublish() = withFiles { src,out,packed,raw ->
        assertThrows(IOException::class.java) {
            StudioTinyAsrPacking.unpack(src,out,packed.size.toLong(),sha(packed),raw.size.toLong()-1,sha(raw),{})
        }
        assertFalse(out.exists())
        var checks = 0
        assertThrows(java.util.concurrent.CancellationException::class.java) {
            StudioTinyAsrPacking.unpack(src,out,packed.size.toLong(),sha(packed),raw.size.toLong(),sha(raw),{
                if (++checks > 12) throw java.util.concurrent.CancellationException("stop")
            })
        }
        assertFalse(out.exists())
        assertArrayEquals(packed,src.readBytes())
    }
}
