package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class NativeAsrMathTest {
    @Test fun whisperRowsOnlyAcceptTheirOwnModelFiles() {
        assertTrue("whisper-turbo-q8.bin" in NativeRecipe.WhisperTurbo.modelFiles)
        assertTrue("ggml-large-v3-turbo-q8_0.bin" in NativeRecipe.WhisperTurbo.modelFiles)
        assertTrue("ggml-large-v2-q8_0.bin" in NativeRecipe.WhisperLarge.modelFiles)
        assertTrue("ggml-large-v3-q5_0.bin" in NativeRecipe.WhisperLarge.modelFiles)
        assertTrue("ggml-kotoba-whisper-v2.0-q5_0.bin" in NativeRecipe.Kotoba.modelFiles)
        val shared = NativeRecipe.entries.flatMap { it.modelFiles }.groupingBy { it }.eachCount().filterValues { it > 1 }
        assertEquals(mapOf("ggml-anime-whisper-q5_0.bin" to 2), shared)
        assertEquals(NativeRecipe.AnimeWhisper.modelFiles, NativeRecipe.ChronosAnime.modelFiles)
    }

    @Test fun fireRedSensitivityMatchesReference() {
        val thresholds = NativeSensitivity.entries.map { it.threshold }
        val minimums = NativeSensitivity.entries.map { it.minSpeechSec to it.minSilenceSec }
        assertEquals(listOf(.5f, .4f, .3f), thresholds)
        assertEquals(listOf(.25f to .25f, .20f to .20f, .15f to .15f), minimums)
    }

    @Test fun animePreviewAcceptsOnlyAttributedConversion() {
        assertEquals(setOf("ggml-anime-whisper-q5_0.bin"), NativeRecipe.AnimeWhisper.modelFiles)
        assertTrue("ggml-kotoba-whisper-v2.0-q5_0.bin" !in NativeRecipe.AnimeWhisper.modelFiles)
    }

    @Test fun animePreviewUsesFireRedFallbackGroupingPerSensitivity() {
        assertEquals(SpeechGrouping(112000L, 16000L, 800L, 4000L),
            animeFireRedGrouping(NativeSensitivity.Conservative))
        assertEquals(SpeechGrouping(96000L, 16000L, 800L, 2400L),
            animeFireRedGrouping(NativeSensitivity.Balanced))
        assertEquals(SpeechGrouping(80000L, 16000L, 800L, 1600L),
            animeFireRedGrouping(NativeSensitivity.Aggressive))
    }

    @Test fun animeTextKeepsOwnSpeechGroupTimesWithoutTimingPunctuation() {
        assertEquals(Cue(1200L, 4500L, "猫。 犬"), animeCue("  猫。 犬  ", 1200L, 4500L))
        assertEquals(null, animeCue(" ", 5L, 10L))
        assertEquals(null, animeCue("こんにちは", 10L, 10L))
    }

    @Test fun speechGroupsArePaddedAndBounded() {
        val input = listOf(SampleSpan(4000, 13000), SampleSpan(15000, 21000), SampleSpan(35000, 162000))
        val output = makeSpeechGroups(input, 163000)
        assertEquals(SampleSpan(2400, 22600), output.first())
        assertEquals(163000, output.last().end)
        assertTrue(output.all { it.end - it.start in 3200..48000 })
        assertTrue(output.zipWithNext().all { (a, b) -> a.end <= b.start })
    }

    @Test fun jniPayloadPreservesSplitUtf8AndOffsets() {
        val raw = "猫".toByteArray()
        val b = ByteBuffer.allocate(512).order(ByteOrder.LITTLE_ENDIAN)
        fun record(start: Long, end: Long, bytes: ByteArray) {
            b.putLong(start).putLong(end).putInt(bytes.size).put(bytes)
        }
        b.putInt(1)
        record(0, 100, "猫。犬".toByteArray())
        b.putInt(4)
        record(10, 20, raw.copyOfRange(0, 1))
        record(20, 35, raw.copyOfRange(1, 3))
        record(35, 36, "。".toByteArray())
        record(50, 80, "犬".toByteArray())
        assertEquals(
            // The punctuation remains text, but its 360 ms end is not the end of speech.
            listOf(Cue(12200, 12350, "猫。"), Cue(12500, 12800, "犬")),
            nativeCues(b.array().copyOf(b.position()), 12000, 13000),
        )
    }

    @Test fun incompleteTokenTimingsUseWholeSegment() {
        val b = ByteBuffer.allocate(256).order(ByteOrder.LITTLE_ENDIAN)
        fun record(start: Long, end: Long, bytes: ByteArray) {
            b.putLong(start).putLong(end).putInt(bytes.size).put(bytes)
        }
        b.putInt(1)
        record(15, 75, "ここです。".toByteArray())
        b.putInt(1)
        record(-1, -1, "ここ".toByteArray())
        assertEquals(listOf(Cue(20150, 20750, "ここです。")),
            nativeCues(b.array().copyOf(b.position()), 20000, 21000))
    }
}
