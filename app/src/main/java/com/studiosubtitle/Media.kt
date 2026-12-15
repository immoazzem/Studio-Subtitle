package com.studiosubtitle

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.system.Os
import java.io.BufferedOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

data class AudioTrack(val index: Int, val label: String)

object StudioMedia {
    const val SAMPLE_RATE = 16_000

    fun audioTracks(context: Context, uri: Uri): List<AudioTrack> {
        val extractor = MediaExtractor()
        try {
            extractor.setDataSource(context, uri, null)
            return (0 until extractor.trackCount).mapNotNull { i ->
                val f = extractor.getTrackFormat(i)
                val mime = f.getString(MediaFormat.KEY_MIME) ?: return@mapNotNull null
                if (!mime.startsWith("audio/")) return@mapNotNull null
                val language = f.getString(MediaFormat.KEY_LANGUAGE)
                AudioTrack(i, listOfNotNull("Track ${i + 1}", language?.takeUnless { it == "und" }, mime.substringAfter('/')).joinToString(" · "))
            }
        } finally { extractor.release() }
    }

    /** Caller must use a unique destination for the source revision and track; call off-main. */
    fun prepare(context: Context, uri: Uri, track: Int, output: File,
                progress: (Float?) -> Unit, checkCancelled: () -> Unit) {
        checkCancelled()
        if (runCatching { wavSampleCount(output) }.getOrDefault(0L) > 0) {
            progress(1f)
            return
        }
        val parent = requireNotNull(output.absoluteFile.parentFile)
        check(parent.isDirectory || parent.mkdirs()) { "Cannot create audio checkpoint directory" }
        val tmp = File(parent, "${output.name}.partial")
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            extractor.setDataSource(context, uri, null)
            require(track in 0 until extractor.trackCount) { "Audio track no longer exists" }
            val format = extractor.getTrackFormat(track)
            val mime = requireNotNull(format.getString(MediaFormat.KEY_MIME))
            require(mime.startsWith("audio/")) { "Selected track is not audio" }
            extractor.selectTrack(track)
            if (mime == "audio/raw") {
                prepareRaw(extractor, format, tmp, output, progress, checkCancelled)
                return
            }
            val decoder = MediaCodec.createDecoderByType(mime)
            codec = decoder
            decoder.configure(format, null, null, 0)
            decoder.start()
            val duration = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            var accepted = 0L
            var inputDone = false
            var outputDone = false
            var framesSeen = 0L
            var lastActivity = android.os.SystemClock.elapsedRealtime()
            var lastReported = -1L
            val info = MediaCodec.BufferInfo()
            progress(if (duration > 0) 0f else null)
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmp), 65_536)).use { out ->
                out.write(ByteArray(44))
                val sink = TimelinePcm({ sample -> out.writeShort(java.lang.Short.reverseBytes(sample).toInt()) }, checkCancelled)
                while (!outputDone) {
                    checkCancelled()
                    if (!inputDone) {
                        val slot = decoder.dequeueInputBuffer(10_000)
                        if (slot >= 0) {
                            val input = checkNotNull(decoder.getInputBuffer(slot)).apply { clear() }
                            val size = extractor.readSampleData(input, 0)
                            if (size < 0) {
                                decoder.queueInputBuffer(slot, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                inputDone = true
                            } else {
                                check(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED == 0) { "Encrypted audio is not supported" }
                                decoder.queueInputBuffer(slot, 0, size, extractor.sampleTime, 0)
                                extractor.advance()
                            }
                            lastActivity = android.os.SystemClock.elapsedRealtime()
                        }
                    }
                    val slot = decoder.dequeueOutputBuffer(info, 10_000)
                    when {
                        slot == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                            val f = decoder.outputFormat
                            rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                            channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                            encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                            lastActivity = android.os.SystemClock.elapsedRealtime()
                        }
                        slot >= 0 -> {
                            try {
                                if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                                    val pcm = checkNotNull(decoder.getOutputBuffer(slot)).duplicate().order(ByteOrder.nativeOrder())
                                    pcm.position(info.offset)
                                    pcm.limit(info.offset + info.size)
                                    val mono = readMono(pcm, rate, channels, encoding)
                                    sink.push(mono, rate, info.presentationTimeUs)
                                    framesSeen += mono.size
                                    val now = android.os.SystemClock.elapsedRealtime()
                                    if (duration > 0 && now - lastReported >= 250L) {
                                        progress((info.presentationTimeUs.toDouble() / duration).toFloat().coerceIn(0f, 0.99f))
                                        lastReported = now
                                    }
                                }
                                outputDone = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                                lastActivity = android.os.SystemClock.elapsedRealtime()
                            } finally { decoder.releaseOutputBuffer(slot, false) }
                        }
                    }
                    check(android.os.SystemClock.elapsedRealtime() - lastActivity < 30_000L) { "Audio decoder stalled" }
                }
                sink.finish()
                accepted = sink.count
            }
            require(framesSeen > 0 && accepted > 0) { "The selected audio track decoded to no samples" }
            checkCancelled()
            commitWave(tmp, output, accepted)
            progress(1f)
        } finally {
            runCatching { codec?.release() }
            extractor.release()
            tmp.delete()
        }
    }

    private fun prepareRaw(extractor: MediaExtractor, f: MediaFormat, tmp: File, output: File,
                           progress: (Float?) -> Unit, checkCancelled: () -> Unit) {
        val rate = f.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
        val duration = if (f.containsKey(MediaFormat.KEY_DURATION)) f.getLong(MediaFormat.KEY_DURATION) else 0L
        var accepted = 0L
        val pcm = ByteBuffer.allocateDirect(1 shl 20).order(ByteOrder.nativeOrder())
        progress(if (duration > 0) 0f else null)
        DataOutputStream(BufferedOutputStream(FileOutputStream(tmp), 65_536)).use { out ->
            out.write(ByteArray(44))
            val sink = TimelinePcm({ out.writeShort(java.lang.Short.reverseBytes(it).toInt()) }, checkCancelled)
            var lastReported = -1L
            while (true) {
                checkCancelled()
                pcm.clear()
                val pts = extractor.sampleTime
                val size = extractor.readSampleData(pcm, 0)
                if (size < 0) break
                pcm.position(0)
                pcm.limit(size)
                sink.push(readMono(pcm, rate, channels, encoding), rate, pts)
                extractor.advance()
                val now = android.os.SystemClock.elapsedRealtime()
                if (duration > 0 && now - lastReported >= 250L) {
                    progress((pts.toDouble() / duration).toFloat().coerceIn(0f, 0.99f))
                    lastReported = now
                }
            }
            sink.finish()
            accepted = sink.count
        }
        require(accepted > 0) { "The selected audio track contains no samples" }
        checkCancelled()
        commitWave(tmp, output, accepted)
        progress(1f)
    }

    private fun readMono(pcm: ByteBuffer, rate: Int, channels: Int, encoding: Int): FloatArray {
        val bytesPerSample = when (encoding) {
            AudioFormat.ENCODING_PCM_16BIT -> 2
            AudioFormat.ENCODING_PCM_FLOAT -> 4
            AudioFormat.ENCODING_PCM_8BIT -> 1
            else -> error("Unsupported decoded PCM format: $encoding")
        }
        require(channels > 0 && rate > 0 && pcm.remaining() % (channels * bytesPerSample) == 0) { "Invalid decoded audio" }
        return FloatArray(pcm.remaining() / (channels * bytesPerSample)) {
            var sum = 0f
            repeat(channels) {
                sum += when (encoding) {
                    AudioFormat.ENCODING_PCM_FLOAT -> pcm.float
                    AudioFormat.ENCODING_PCM_8BIT -> ((pcm.get().toInt() and 255) - 128) / 128f
                    else -> pcm.short / 32768f
                }
            }
            sum / channels
        }
    }

    private fun commitWave(tmp: File, output: File, samples: Long) {
        RandomAccessFile(tmp, "rw").use { f ->
            writeHeader(f, samples)
            f.fd.sync()
        }
        Os.rename(tmp.absolutePath, output.absolutePath)
    }

    fun wavSampleCount(file: File): Long = RandomAccessFile(file, "r").use { checkHeader(it) }

    fun readWavWindow(file: File, startSample: Long, sampleCount: Int): FloatArray {
        require(startSample >= 0 && sampleCount >= 0)
        return RandomAccessFile(file, "r").use { f ->
            val count = checkHeader(f)
            require(startSample <= count && sampleCount.toLong() <= count - startSample) { "Audio window exceeds WAV data" }
            f.seek(44L + 2L * startSample)
            val bytes = ByteArray(Math.multiplyExact(sampleCount, 2))
            f.readFully(bytes)
            FloatArray(sampleCount) { i ->
                ((bytes[2 * i].toInt() and 255) or (bytes[2 * i + 1].toInt() shl 8)).toShort() / 32768f
            }
        }
    }

    private fun checkHeader(f: RandomAccessFile): Long {
        require(f.length() >= 44L) { "Incomplete audio checkpoint" }
        require(f.readInt() == 0x52494646)
        require(Integer.toUnsignedLong(Integer.reverseBytes(f.readInt())) + 8 == f.length())
        require(f.readLong() == 0x57415645666d7420L)
        require(Integer.reverseBytes(f.readInt()) == 16)
        require(java.lang.Short.reverseBytes(f.readShort()).toInt() == 1)
        require(java.lang.Short.reverseBytes(f.readShort()).toInt() == 1)
        require(Integer.reverseBytes(f.readInt()) == SAMPLE_RATE)
        require(Integer.reverseBytes(f.readInt()) == SAMPLE_RATE * 2)
        require(java.lang.Short.reverseBytes(f.readShort()).toInt() == 2)
        require(java.lang.Short.reverseBytes(f.readShort()).toInt() == 16)
        require(f.readInt() == 0x64617461)
        val bytes = Integer.toUnsignedLong(Integer.reverseBytes(f.readInt()))
        require(bytes > 0 && bytes % 2 == 0L && bytes + 44 == f.length()) { "Invalid audio checkpoint length" }
        return bytes / 2
    }

    private fun writeHeader(f: RandomAccessFile, samples: Long) {
        val data = Math.multiplyExact(samples, 2L)
        require(data <= 0xffff_ffffL - 36) { "Audio exceeds WAV capacity" }
        f.seek(0L)
        f.writeBytes("RIFF"); f.writeInt(Integer.reverseBytes((36L + data).toInt()))
        f.writeBytes("WAVEfmt "); f.writeInt(Integer.reverseBytes(16))
        f.writeShort(0x0100); f.writeShort(0x0100)
        f.writeInt(Integer.reverseBytes(SAMPLE_RATE)); f.writeInt(Integer.reverseBytes(SAMPLE_RATE * 2))
        f.writeShort(0x0200); f.writeShort(0x1000)
        f.writeBytes("data"); f.writeInt(Integer.reverseBytes(data.toInt()))
    }
}

/** A streaming resampler on a media-relative time line. Keeps RAM bounded per codec buffer. */
internal class TimelinePcm(private val write: (Short) -> Unit, private val cancelled: () -> Unit) {
    var count: Long = 0; private set
    private var previous = 0f
    private var lastUs = Double.NaN
    private var previousRate = 0
    private val step = 1_000_000.0 / StudioMedia.SAMPLE_RATE

    fun push(samples: FloatArray, rate: Int, pts: Long) {
        if (samples.isEmpty()) return
        require(rate > 0)
        val sourceStep = 1_000_000.0 / rate
        var start = pts.toDouble()
        if (lastUs.isNaN()) {
            silenceUntil((start / step).roundToLong())
            lastUs = start - sourceStep
            previous = samples.first()
        } else {
            val expected = lastUs + 1_000_000.0 / previousRate
            if (abs(start - expected) <= maxOf(2_000.0, 2 * sourceStep)) {
                // Container timestamps have limited precision. Don't introduce gaps due to jitter.
                start = expected
            } else if (start > expected) {
                finishInterval(expected)
                silenceUntil((start / step).roundToLong())
                lastUs = start - sourceStep
                previous = samples.first()
            }
        }
        for (i in samples.indices) {
            val t = start + i * sourceStep
            if (t <= lastUs) continue // Overlapping/repeated codec timestamp.
            val current = samples[i]
            while (count * step <= t + 0.000001) {
                val amount = ((count * step - lastUs) / (t - lastUs)).coerceIn(0.0, 1.0)
                emit((previous + (current - previous) * amount).toFloat())
            }
            lastUs = t
            previous = current
        }
        previousRate = rate
    }

    fun finish() {
        if (!lastUs.isNaN()) finishInterval(lastUs + 1_000_000.0 / previousRate)
    }

    private fun finishInterval(end: Double) {
        while (count * step < end - 0.000001) emit(previous)
    }
    private fun silenceUntil(target: Long) {
        while (count < target) emit(0f)
    }
    private fun emit(x: Float) {
        if (count % 4096L == 0L) cancelled()
        require(count < (0xffff_ffffL - 36) / 2) { "Audio exceeds WAV capacity" }
        val clean = if (x.isFinite()) x else 0f
        write((clean * 32768).coerceIn(-32768f, 32767f).roundToInt().toShort())
        count++
    }
}

