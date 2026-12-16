package com.studiosubtitle

import android.os.ParcelFileDescriptor
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Disposable x86 app instrumentation only. Works on the normalized app WAV, not FLOAT32 test input. */
internal object ClassicLongJobCoordinator {
    init { System.loadLibrary("trial_ct2") }

    fun recognize(root: File, wav: File, samples: Long, checkpoint: () -> Unit): List<Cue> {
        checkpoint()
        require(samples in 480_001L..1_488_000L && StudioMedia.wavSampleCount(wav) == samples)
        val model = File(root, "model")
        StudioClassicCt2Model.verify(model, checkpoint)
        val read: (Long, Int) -> FloatArray = { start, count ->
            checkpoint()
            StudioMedia.readWavWindow(wav, start, count)
        }
        val spans = mutableListOf<StudioClassicSpeechMap.Span>()
        val detector = StudioSileroV6Spans(samples, StudioSileroV6Spans.Options(minSilenceMs = 400, padMs = 100)) {
            spans += StudioClassicSpeechMap.Span(it.start, it.end)
        }
        StudioSileroV6TrialOrt.scan(File(root, "silero.onnx"), samples, read, checkCancelled = checkpoint) { _, probs ->
            detector.accept(probs)
        }
        detector.finish()
        check(spans.isNotEmpty())
        val map = StudioClassicSpeechMap(spans, samples)
        require(map.samples in 1..960_000L) { "Fixture exceeds the verified native snapshot bound." }
        val spool = File.createTempFile("classic-long-speech-", ".tmp", root)
        val control = StudioClassicTrialNative.Control { checkpoint() }
        val api = StudioClassicTrialNative()
        var handle = 0L
        try {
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
            ParcelFileDescriptor.open(spool, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                handle = api.open(model.absolutePath, fd.fd, map.samples.toInt(), control)
            }
            check(handle > 0)
            val endFrame = map.samples / 160
            val cues = mutableListOf<Cue>()
            var cursor = 0L
            var windows = 0
            var previousEnd = 0L
            while (cursor < endFrame) {
                checkpoint()
                check(++windows <= 20)
                val packet = StudioClassicLongTrial.parsePacket(api.decode(handle, cursor, minOf(endFrame - cursor, 3000).toInt(), control))
                check(!packet.capped)
                val step = StudioClassicSeek.advance(cursor, endFrame, packet.ids, packet.noSpeech)
                check(step.nextFrame > cursor && step.segments.all { it.timing == StudioClassicSeek.Timing.MEASURED })
                val covered = step.segments.sumOf { segment -> segment.tokens.count { it < 50257 } }
                if (covered < packet.ids.count { it < 50257 }) check(step.retryTail && step.nextFrame < endFrame)
                for (s in step.segments) {
                    val start = map.originalSample(s.startFrame * 160, false)
                    val end = map.originalSample(s.endFrame * 160, true)
                    val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(
                        api.text(handle, s.tokens.filter { it < 50257 }.toIntArray()))).toString().trim()
                    check(text.isNotBlank() && start >= previousEnd && end > start && end <= samples)
                    check(start / 16 < end / 16)
                    cues += Cue(start / 16, end / 16, text)
                    previousEnd = end
                }
                cursor = step.nextFrame
            }
            checkpoint()
            return cues
        } finally {
            try { if (handle != 0L) check(api.close(handle)) }
            finally { spool.delete() }
        }
    }
}
