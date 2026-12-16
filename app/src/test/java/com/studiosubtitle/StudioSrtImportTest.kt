package com.studiosubtitle

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StudioSrtImportTest {
    private val time = "00:00:00,010 --> 00:00:01,250"
    private fun parse(s: String) = StudioSrtImport.parse(s.toByteArray(Charsets.UTF_8))
    private fun bad(message: String, block: () -> Unit): StudioSrtImport.Failure {
        val e = assertThrows(StudioSrtImport.Failure::class.java, block)
        assertTrue(e.message.orEmpty(), e.message.orEmpty().contains(message))
        return e
    }

    @Test fun unicodeCrLfAndCueOrder() {
        val s = "\uFEFF\r\n8888888888888888888888888888\r\n$time\r\n  日本語\r\n字幕𠮷。 \r\n\r\n03\r\n00:00:00.000 --> 00:00:02.000\r\n次の字幕"
        assertEquals(listOf(Cue(10,1250,"  日本語\n字幕𠮷。 "), Cue(0,2000,"次の字幕")), parse(s))
    }

    @Test fun explicitUtf16Only() {
        val s="$time\nおはよう。𠮷"
        for ((bom, charset) in listOf(byteArrayOf(-1,-2) to Charsets.UTF_16LE,
                                       byteArrayOf(-2,-1) to Charsets.UTF_16BE)) {
            assertEquals(listOf(Cue(10,1250,"おはよう。𠮷")),StudioSrtImport.parse(bom+s.toByteArray(charset)))
            bad("encoding") { StudioSrtImport.parse(s.toByteArray(charset)) }
        }
        bad("UTF-32") { StudioSrtImport.parse(byteArrayOf(-1,-2,0,0)) }
        bad("encoding") { StudioSrtImport.parse(("$time\n").toByteArray()+byteArrayOf(-61, 0x28)) }
    }

    @Test fun exportRoundTripPreservesTimesAndMultilineText() {
        val a=listOf(Cue(10,1250,"  日本語\n次の行 "),Cue(1200,2100,"次の字幕"))
        assertEquals(a,parse(Subtitle.srt(a,preserveRecognizerSpacing=true)))
    }

    @Test fun rejectsFileAtomicallyOnLateInvalidCue() {
        val e=bad("end time") { parse("1\n$time\n日本語\n\n2\n00:00:03,000 --> 00:00:02,000\n不正") }
        assertEquals(6,e.line)
        bad("blank line") { parse("1\n$time\n日本語\n3\n$time\n字幕") }
        bad("no subtitle text") { parse("$time\n\n") }
        bad("Missing timestamp") { parse("123") }
        bad("no subtitle cues") { parse("\n\t\r\n") }
    }

    @Test fun rejectsNonSrtAndInvalidTimeRanges() {
        bad("Only SubRip") { parse("WEBVTT\n$time\n字幕") }
        bad("Only SubRip") { parse("[Script Info]\n$time\n字幕") }
        for (t in listOf("1000:00:00,000","00:60:00,000","00:00:60,000","00:00:00,1","-00:00:01,000")) {
            bad("Expected an SRT") { parse("$t --> 999:00:01,000\n字") }
        }
        assertEquals(3_596_400_000L,parse("999:00:00,000 --> 999:00:01,000\n字").single().startMs)
        bad("control character") { parse("$time\n字\u0000 幕") }
    }

    @Test fun byteCueAndAggregateLimits() {
        assertEquals(4096,parse("$time\n" + "a".repeat(4096)).single().text.length)
        bad("4,096") { parse("$time\n" + "あ".repeat(1366)) }
        val s=("$time\n" + "あ".repeat(1300) + "\n\n").repeat(1100)
        val utf16=byteArrayOf(-1,-2)+s.toByteArray(Charsets.UTF_16LE)
        assertTrue(utf16.size<StudioSrtImport.MAX_FILE_BYTES)
        bad("Decoded subtitle text exceeds") { StudioSrtImport.parse(utf16) }
        bad("4 MiB") { StudioSrtImport.parse(ByteArray(StudioSrtImport.MAX_FILE_BYTES+1)) }
        bad("4 MiB") {
            StudioSrtImport.parse(ByteArrayInputStream(ByteArray(StudioSrtImport.MAX_FILE_BYTES+1)))
        }
        assertEquals(20_000, parse("$time\n字\n\n".repeat(20_000)).size)
        bad("20,000") { parse("$time\n字\n\n".repeat(20_001)) }
    }

    @Test fun cancelAndStreamOwnership() {
        lateinit var source: ByteArrayInputStream
        var closed=false
        source=object : ByteArrayInputStream(("$time\n日本語").toByteArray()) {
            override fun close() { closed=true }
        }
        assertEquals("日本語",StudioSrtImport.parse(source).single().text)
        assertFalse(closed)
        assertThrows(CancellationException::class.java) {
            StudioSrtImport.parse(object : InputStream() {
                override fun read(): Int = error("Should cancel before reading")
            }) { throw CancellationException("stopped") }
        }
        var polls=0
        assertThrows(CancellationException::class.java) {
            StudioSrtImport.parse("$time\n日本語\n次".toByteArray()) {
                if (++polls==3) throw CancellationException("during parse")
            }
        }
    }
}
