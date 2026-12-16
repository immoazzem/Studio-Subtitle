package com.studiosubtitle

import android.os.ParcelFileDescriptor
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Bounded opt-in CPU engine for app-private normalized WAV checkpoints. */
internal object StudioClassicLongEngine {
    init { System.loadLibrary("studiosubtitle_classic_ct2") }

    fun recognize(wav: File, tinyDirectory: File, silero: File, checkpoint: () -> Unit,
                  onStage: (String, Float?) -> Unit = { _, _ -> }): List<Cue> {
        checkpoint()
        val samples = StudioMedia.wavSampleCount(wav)
        require(samples in 480_001L..1_920_000L) { "Classic long requires audio longer than 30 seconds and no longer than 120 seconds." }
        val originalLength = wav.length()
        val originalModified = wav.lastModified()
        val model = tinyDirectory
        onStage("Verifying Classic models", null)
        StudioClassicCt2Model.verify(model, checkpoint)
        val read: (Long, Int) -> FloatArray = { start, count ->
            checkpoint()
            StudioMedia.readWavWindow(wav, start, count)
        }
        val spans = mutableListOf<StudioClassicSpeechMap.Span>()
        val detector = StudioSileroV6Spans(samples, StudioSileroV6Spans.Options(minSilenceMs = 400, padMs = 100)) {
            spans += StudioClassicSpeechMap.Span(it.start, it.end)
        }
        onStage("Detecting speech · Silero", null)
        StudioSileroV6Ort.scan(silero, samples, read, checkCancelled = checkpoint) { _, probs ->
            detector.accept(probs)
        }
        detector.finish()
        check(spans.isNotEmpty()) { "No Japanese speech was detected. Your audio was kept; no subtitles were saved." }
        val map = StudioClassicSpeechMap(spans, samples)
        require(map.samples in 1..1_920_000L) { "Audio exceeds the verified native snapshot bound." }
        val spool = File.createTempFile("classic-long-speech-", ".tmp", checkNotNull(wav.parentFile))
        val control = StudioClassicLongNative.Control { checkpoint() }
        val api = StudioClassicLongNative()
        var handle = 0L
        var originalFailure: Throwable? = null
        try {
            onStage("Preparing detected speech", null)
            spool.outputStream().buffered().use { out ->
                var at = 0L
                while (at < map.samples) {
                    checkpoint()
                    val n = minOf(32_768L, map.samples - at).toInt()
                    val bytes = ByteBuffer.allocate(n * 4).order(ByteOrder.LITTLE_ENDIAN)
                    bytes.asFloatBuffer().put(map.read(at, n, read))
                    out.write(bytes.array())
                    at += n
                }
            }
            onStage("Preparing Classic decoder", null)
            ParcelFileDescriptor.open(spool, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                handle = api.open(model.absolutePath, fd.fd, map.samples.toInt(), control)
            }
            check(handle > 0) { "Could not open the Classic decoder. Verify the Tiny model and try again." }
            val endFrame = map.samples / 160
            val cues = mutableListOf<Cue>()
            var cursor = 0L
            var windows = 0
            var previousEnd = 0L
            while (cursor < endFrame) {
                checkpoint()
                onStage("Transcribing Japanese · Classic", cursor.toFloat() / endFrame)
                check(++windows <= 20) { "Classic exceeded the safe timing-window limit. Try a shorter clip; your audio was kept." }
                val packet = StudioClassicLongTrial.parsePacket(api.decode(handle, cursor, minOf(endFrame - cursor, 3000).toInt(), control))
                check(!packet.capped) { "Classic hit its per-window decode limit. Try a shorter clip; no subtitles were saved." }
                val step = StudioClassicSeek.advance(cursor, endFrame, packet.ids, packet.noSpeech)
                check(step.nextFrame > cursor && step.segments.all { it.timing == StudioClassicSeek.Timing.MEASURED }) {
                    "Classic could not measure every subtitle boundary. Try a shorter clip; no subtitles were saved."
                }
                val covered = step.segments.sumOf { segment -> segment.tokens.count { it < 50257 } }
                if (covered < packet.ids.count { it < 50257 }) {
                    check(step.retryTail && step.nextFrame < endFrame) {
                        "Classic could not resolve the ending subtitle timing. Your audio was kept; no subtitles were saved."
                    }
                }
                for (s in step.segments) {
                    val start = map.originalSample(s.startFrame * 160, false)
                    val end = map.originalSample(s.endFrame * 160, true)
                    val text = try {
                        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(
                            api.text(handle, s.tokens.filter { it < 50257 }.toIntArray()))).toString().trim()
                    } catch (e: java.nio.charset.CharacterCodingException) {
                        throw java.io.IOException("Classic returned invalid Japanese text. No subtitles were saved.", e)
                    }
                    check(text.isNotBlank() && start >= previousEnd && end > start && end <= samples &&
                        start / 16 < end / 16) {
                        "Classic returned invalid or overlapping subtitle cues. Your audio was kept; no subtitles were saved."
                    }
                    cues += Cue(start / 16, end / 16, text)
                    previousEnd = end
                }
                cursor = step.nextFrame
            }
            checkpoint()
            check(wav.length() == originalLength && wav.lastModified() == originalModified) {
                "The normalized checkpoint changed during recognition."
            }
            check(cues.isNotEmpty()) { "Classic found no usable timed Japanese speech. No subtitles were saved." }
            return cues
        } catch (failure: Throwable) {
            originalFailure = failure
            throw failure
        } finally {
            try {
                if (handle != 0L) check(api.close(handle)) {
                    "Could not release the Classic decoder. Reopen Studio Subtitle before retrying."
                }
            } catch (closeFailure: Throwable) {
                val prior = originalFailure
                if (prior == null) throw closeFailure
                if (prior !== closeFailure) prior.addSuppressed(closeFailure)
            } finally {
                spool.delete()
            }
        }
    }
}
