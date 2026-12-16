package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Internal validation adapter only: no app route, model loading, or durable saves. */
internal object StudioClassicLongTrial {
    private const val maxSourceSamples = 120L * 16000
    private const val maxWindows = 1500
    private const val maxCues = 2500
    private const val maxCueBytes = 4096
    private const val maxTextBytes = 4 * 1024 * 1024
    private const val eot = 50257

    data class Packet(val ids: List<Int>, val score: Float, val noSpeechProbability: Float,
                      val capped: Boolean, val noSpeech: Boolean)
    enum class Status { COMPLETE, NO_TIMED_SPEECH, INCOMPLETE }
    data class Result(val status: Status, val measured: List<Cue>, val windows: Int)
    interface Session {
        /** An already-open session; must return only genuine decoder metadata for this window. */
        fun decode(offsetFrame: Long, count: Int, checkCancelled: () -> Unit): ByteArray
        /** Real ByteLevel decoding for text IDs; no invented replacements. */
        fun text(ids: List<Int>): ByteArray
    }

    fun parsePacket(bytes: ByteArray): Packet {
        fun valid(ok: Boolean) = require(ok) { "Invalid Classic trial decoder payload." }
        valid(bytes.size in 20..1812 && bytes.size % 4 == 0)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        valid(b.int == 0x314c5443)
        val flags = b.int
        val count = b.int
        val score = b.float
        val noSpeech = b.float
        valid(flags in 0..2 && count in 0..448 && count * 4 == b.remaining() &&
            score.isFinite() && noSpeech in 0f..1f)
        val ids = List(count) { b.int.also { valid(it in 0..51864) } }
        return Packet(ids, score, noSpeech, flags == 1, flags == 2)
    }

    fun run(
        originalSamples: Long,
        speech: List<StudioClassicSpeechMap.Span>,
        session: Session,
        checkCancelled: () -> Unit = {},
        progress: (consumedFrames: Long, totalFrames: Long) -> Unit = { _, _ -> },
    ): Result {
        checkCancelled()
        require(originalSamples in 1..maxSourceSamples && speech.size <= 4096) {
            "Classic instrumentation accepts at most 120 seconds."
        }
        val map = StudioClassicSpeechMap(speech, originalSamples)
        val total = map.samples / 160
        if (total == 0L) return Result(Status.NO_TIMED_SPEECH, emptyList(), 0)
        val cues = mutableListOf<Cue>()
        var cursor = 0L
        var windows = 0
        var chars = 0
        var retryPending = false
        var pendingText = emptyList<Int>()
        fun result(status: Status): Result {
            checkCancelled()
            return Result(status, cues.toList(), windows)
        }
        while (cursor < total) {
            checkCancelled()
            if (windows == maxWindows) return result(Status.INCOMPLETE)
            val count = minOf(3000L, total - cursor).toInt()
            val wire = session.decode(cursor, count, checkCancelled)
            checkCancelled()
            val packet = parsePacket(wire)
            windows++
            if (packet.capped) return result(Status.INCOMPLETE)
            val textIds = if (packet.noSpeech) emptyList() else packet.ids.filter { it < eot }
            // A silent/empty retry does not establish the known unfinished dialogue was recovered.
            if (retryPending && (textIds.isEmpty() || textIds.take(pendingText.size) != pendingText)) {
                return result(Status.INCOMPLETE)
            }
            val step = StudioClassicSeek.advance(cursor, total, packet.ids, packet.noSpeech, checkCancelled)
            if (step.segments.any { it.timing != StudioClassicSeek.Timing.MEASURED }) {
                return result(Status.INCOMPLETE)
            }
            val measuredIds = step.segments.flatMap { it.tokens.filter { id -> id < eot } }
            if (measuredIds.size > textIds.size || measuredIds != textIds.take(measuredIds.size)) {
                return result(Status.INCOMPLETE)
            }
            if (measuredIds.size < textIds.size && !step.retryTail) return result(Status.INCOMPLETE)
            retryPending = step.retryTail
            pendingText = textIds.drop(measuredIds.size)
            for (segment in step.segments) {
                checkCancelled()
                val start = map.originalSample(segment.startFrame * 160, false) / 16
                val end = map.originalSample(segment.endFrame * 160, true) / 16
                val bytes = session.text(segment.tokens.filter { it < eot })
                if (bytes.size !in 1..maxCueBytes || chars + bytes.size > maxTextBytes || cues.size >= maxCues) {
                    return result(Status.INCOMPLETE)
                }
                val text = try { Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString() }
                catch (_: java.nio.charset.CharacterCodingException) { return result(Status.INCOMPLETE) }
                if (text.isBlank() || start < (cues.lastOrNull()?.endMs ?: 0) || end <= start ||
                    end > originalSamples / 16) return result(Status.INCOMPLETE)
                chars += bytes.size
                cues += Cue(start, end, text)
            }
            cursor = step.nextFrame
            progress(cursor, total)
        }
        return result(if (retryPending) Status.INCOMPLETE else if (cues.isEmpty()) Status.NO_TIMED_SPEECH else Status.COMPLETE)
    }
}
