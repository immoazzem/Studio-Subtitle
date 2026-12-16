package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/**
 * Guarded, frame-native subtitle mapping for the optional Chronos wav2vec2 JA aligner.
 * Inspired by WhisperJAV v1.10.4's T2/T3 and alignment sentinel; not desktop interpolation,
 * Whisper-DTW timing, sentence splitting, or recognition verification.
 */
internal object ChronosAlignment {
    enum class Reason {
        ALIGNED, MALFORMED_PAYLOAD, NO_ALIGNMENT, SHORT_TEXT, INVALID_BOUNDS,
        TEXT_MISMATCH, INCOMPLETE_MAPPING, COLLAPSED,
    }

    data class Outcome(val cue: Cue, val aligned: Boolean, val reason: Reason)

    private data class UnitTime(val text: String, val startCs: Long, val endCs: Long)
    private data class Word(val unit: UnitTime, val chars: List<UnitTime>)
    private const val maxPayload = 512 * 1024
    private const val maxUnits = 4096
    private const val maxTextBytes = 32 * 1024

    /**
     * Native times are group-relative 10 ms ticks. [groupOriginMs] must correspond exactly
     * to sample zero submitted to the aligner (excluding any ASR-only model padding).
     * [finalVadEndMs] is the fixed display right edge; it never extends the raw cue.
     * Fallback returns [raw] untouched, including its complete recognizer text.
     */
    fun apply(
        raw: Cue,
        payload: ByteArray,
        groupOriginMs: Long = raw.startMs,
        finalVadEndMs: Long = raw.endMs,
    ): Outcome {
        fun fallback(reason: Reason) = Outcome(raw, false, reason)
        if (groupOriginMs !in 0..raw.startMs || raw.startMs >= finalVadEndMs ||
            finalVadEndMs > raw.endMs
        ) return fallback(Reason.INVALID_BOUNDS)
        if (payload.isEmpty()) return fallback(Reason.NO_ALIGNMENT)
        val words = decode(payload) ?: return fallback(Reason.MALFORMED_PAYLOAD)
        if (words.isEmpty()) return fallback(Reason.NO_ALIGNMENT)
        val expected = spoken(raw.text)
        val characterCount = expected.codePointCount(0, expected.length)
        // No native confidence or acoustic scoring: short responses are easy to force
        // onto unrelated speech. Do not move their VAD timestamps.
        if (characterCount < 3) return fallback(Reason.SHORT_TEXT)
        if (words.joinToString("") { spoken(it.unit.text) } != expected) {
            return fallback(Reason.TEXT_MISMATCH)
        }

        val maxCs = (finalVadEndMs - groupOriginMs) / 10
        var first = -1L
        var previousEnd = -1L
        for (word in words) {
            val wordText = spoken(word.unit.text)
            if (word.chars.joinToString("") { spoken(it.text) } != wordText) {
                return fallback(Reason.INCOMPLETE_MAPPING)
            }
            if (wordText.isEmpty()) continue
            if (!inBounds(word.unit, maxCs)) return fallback(Reason.INVALID_BOUNDS)
            if (word.unit.endCs == word.unit.startCs) return fallback(Reason.INCOMPLETE_MAPPING)
            for (unit in word.chars) {
                val content = spoken(unit.text)
                if (content.isEmpty()) continue
                if (content.codePointCount(0, content.length) != 1) return fallback(Reason.INCOMPLETE_MAPPING)
                if (!inBounds(unit, maxCs) || unit.startCs < word.unit.startCs ||
                    unit.endCs > word.unit.endCs
                ) return fallback(Reason.INVALID_BOUNDS)
                if (unit.startCs == unit.endCs) return fallback(Reason.INCOMPLETE_MAPPING)
                if (unit.startCs < previousEnd) return fallback(Reason.INVALID_BOUNDS)
                if (first < 0) first = unit.startCs
                previousEnd = unit.endCs
            }
        }
        if (first < 0) return fallback(Reason.INCOMPLETE_MAPPING)
        val start = groupOriginMs + first * 10
        val measuredMs = (previousEnd - first) * 10
        // Upstream sentinel thresholds restricted here to this one group, plus a short
        // capture floor. These are plausibility checks, never ASR confidence.
        if (measuredMs < 120 || characterCount * 1000.0 / measuredMs > 50.0 ||
            (characterCount > 10 &&
                (measuredMs < 500 || measuredMs.toDouble() / (finalVadEndMs - groupOriginMs) < .05))
        ) return fallback(Reason.COLLAPSED)
        if (start < raw.startMs || finalVadEndMs - start < 200) return fallback(Reason.INVALID_BOUNDS)
        return Outcome(raw.copy(startMs = start, endMs = finalVadEndMs), true, Reason.ALIGNED)
    }

    // The head rows are the same align_words ABI used by the upstream Python binding.
    // Keep the existing stricter Android per-frame validation before allowing a split.
    fun prepareCombined(cue: Cue, span: SampleSpan, payload: ByteArray): List<ChronosAlignedText.Unit> {
        val audioStartMs = span.start / 16
        if (audioStartMs < 0 || span.end <= span.start ||
            !apply(cue.copy(startMs = audioStartMs), payload, audioStartMs, cue.endMs).aligned) return emptyList()
        val words = decode(payload) ?: return emptyList()
        return ChronosAlignedText.attach(cue.text, words.map {
            ChronosAlignedText.Unit(it.unit.text, it.unit.startCs / 100.0, it.unit.endCs / 100.0)
        }, (span.end - span.start) / 16000.0)
    }

    private fun inBounds(unit: UnitTime, maxCs: Long): Boolean =
        unit.startCs >= 0 && unit.endCs >= unit.startCs && unit.endCs <= maxCs

    private fun decode(payload: ByteArray): List<Word>? {
        if (payload.size !in 4..maxPayload) return null
        val data = ByteBuffer.wrap(payload).order(ByteOrder.LITTLE_ENDIAN)
        val utf8 = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)

        fun unit(): UnitTime? {
            if (data.remaining() < 20) return null
            val start = data.long
            val end = data.long
            val length = data.int
            if (length !in 1..minOf(maxTextBytes, data.remaining())) return null
            val bytes = data.slice().apply { limit(length) }
            val text = try { utf8.decode(bytes).toString() } catch (_: CharacterCodingException) { return null }
            data.position(data.position() + length)
            return UnitTime(text, start, end)
        }

        val count = data.int
        if (count !in 0..minOf(maxUnits, data.remaining() / 25)) return null
        var budget = maxUnits - count
        val words = ArrayList<Word>(count)
        repeat(count) {
            val head = unit() ?: return null
            if (data.remaining() < 4) return null
            val size = data.int
            if (size !in 0..minOf(budget, data.remaining() / 21)) return null
            budget -= size
            val chars = ArrayList<UnitTime>(size)
            repeat(size) { chars.add(unit() ?: return null) }
            words.add(Word(head, chars))
        }
        return words.takeUnless { data.hasRemaining() }
    }

    private fun spoken(text: String): String = buildString {
        var at = 0
        while (at < text.length) {
            val cp = text.codePointAt(at)
            at += Character.charCount(cp)
            if (!Character.isWhitespace(cp) && !Character.isSpaceChar(cp) && cp != 0x85 &&
                Character.getType(cp) !in nonSpokenCategories
            ) appendCodePoint(cp)
        }
    }

    private val nonSpokenCategories = setOf(
        Character.CONNECTOR_PUNCTUATION.toInt(), Character.DASH_PUNCTUATION.toInt(),
        Character.START_PUNCTUATION.toInt(), Character.END_PUNCTUATION.toInt(),
        Character.INITIAL_QUOTE_PUNCTUATION.toInt(), Character.FINAL_QUOTE_PUNCTUATION.toInt(),
        Character.OTHER_PUNCTUATION.toInt(), Character.MATH_SYMBOL.toInt(),
        Character.CURRENCY_SYMBOL.toInt(), Character.MODIFIER_SYMBOL.toInt(),
        Character.OTHER_SYMBOL.toInt(),
    )
}
