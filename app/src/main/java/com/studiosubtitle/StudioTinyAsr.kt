package com.studiosubtitle

import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.file.Files
import org.json.JSONArray

/** Separate native library; never loads Whisper, FireRed or ChronosJAV. */
internal object StudioTinyAsrNative {
    init { System.loadLibrary("studiosubtitle_tinyasr") }
    external fun open(asrPath: String, vadPath: String, threads: Int): Long
    external fun newFile(model: Long): Long
    external fun push(session: Long, pcm: FloatArray)
    external fun next(session: Long): ByteArray?
    external fun finish(session: Long)
    external fun closeFile(session: Long)
    external fun closeModel(model: Long)
}

/** Full-context file engine. A return value is complete; partial UI results are never saved. */
internal object StudioTinyAsr {
    private const val INPUT_SAMPLES = 32_000

    private fun decodeWords(bytes: ByteArray): List<StudioTinyAsrTiming.Word> {
        require(bytes.size <= 4 * 1024 * 1024) { "TinyASR returned an oversized word batch." }
        val json = Charsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(bytes)).toString()
        val values = JSONArray(json)
        require(values.length() <= 65_536) { "TinyASR returned too many words in a batch." }
        return List(values.length()) { i ->
            val row = values.getJSONObject(i)
            require(row.get("text") is String && row.get("start") is Number && row.get("end") is Number)
            val hasJoin = row.has("join")
            require(!hasJoin || row.get("join") is Boolean)
            StudioTinyAsrTiming.Word(row.getString("text"), row.getDouble("start"), row.getDouble("end"),
                hasJoin && row.getBoolean("join"))
        }
    }

    fun transcribe(wav: File, model: File, vad: File, scratchRoot: File, check: () -> Unit,
                   progress: (String, Float?) -> Unit, onRecognized: (List<Cue>) -> Unit = {}): List<Cue> {
        check()
        val samples = StudioMedia.wavSampleCount(wav)
        val duration = (samples * 1000L + 15999L) / 16_000L
        require(samples > 0 && duration > 0)
        require(model.name == StudioTinyAsrModels.japanese.name && vad.name == StudioTinyAsrModels.vad.name) {
            "The selected TinyASR Japanese model files do not match."
        }
        if (!scratchRoot.isDirectory && !scratchRoot.mkdirs()) throw IOException("Could not prepare TinyASR private storage.")
        // Old job-private scratch belongs only to this engine. Never touch installed
        // files or shared storage, and don't retire a recent/live workspace.
        val old = System.currentTimeMillis() - 24L * 60 * 60 * 1000L
        scratchRoot.listFiles()?.filter { it.isDirectory && it.name.startsWith("tinyasr-job-") &&
            it.lastModified() in 1 until old }?.forEach { path -> runCatching { path.deleteRecursively() } }
        val dir = Files.createTempDirectory(scratchRoot.toPath(), "tinyasr-job-").toFile()
        try {
            val rawModel = File(dir,"ja.tzf"); val rawVad = File(dir,"silero_vad.onnx")
            val required = StudioTinyAsrModels.japaneseRawBytes + StudioTinyAsrModels.vadRawBytes +
                maxOf(StudioTinyAsrModels.japanese.bytes, StudioTinyAsrModels.vad.bytes) + 8L * 1024 * 1024
            if (dir.usableSpace < required) throw IOException("Not enough private storage to unpack TinyASR models.")
            progress("Verifying and unpacking TinyASR Japanese", null)
            try {
                StudioTinyAsrPacking.unpack(model, rawModel, StudioTinyAsrModels.japanese.bytes,
                    StudioTinyAsrModels.japanese.sha, StudioTinyAsrModels.japaneseRawBytes, StudioTinyAsrModels.japaneseRawSha, check)
                progress("Verifying and unpacking Silero VAD", null)
                StudioTinyAsrPacking.unpack(vad, rawVad, StudioTinyAsrModels.vad.bytes,
                    StudioTinyAsrModels.vad.sha, StudioTinyAsrModels.vadRawBytes, StudioTinyAsrModels.vadRawSha, check)
            } catch (e: VerifiedModelCopy.VerificationFailure) {
                throw IOException("TinyASR model verification failed. Restore a verified model backup. Existing audio and subtitles were kept.", e)
            }
            check()
            progress("Loading TinyASR Japanese", null)
            val handle = StudioTinyAsrNative.open(rawModel.absolutePath, rawVad.absolutePath,
                Runtime.getRuntime().availableProcessors().coerceIn(1, 4))
            check(handle > 0) { "TinyASR could not load the Japanese models." }
            try {
                check()
                val session = StudioTinyAsrNative.newFile(handle)
                check(session > 0) { "TinyASR could not start Japanese recognition." }
                try {
                    val timing = StudioTinyAsrTiming(duration)
                    val result = ArrayList<Cue>()
                    fun drain() {
                        while (true) {
                            check()
                            val bytes = StudioTinyAsrNative.next(session)
                            check()
                            if (bytes == null) break
                            val cues = timing.piece(decodeWords(bytes))
                            result.addAll(cues)
                            if (cues.isNotEmpty()) onRecognized(cues)
                        }
                    }
                    var offset = 0L
                    progress("Feeding audio to TinyASR", 0f)
                    while (offset < samples) {
                        check()
                        val n = minOf(INPUT_SAMPLES.toLong(), samples - offset).toInt()
                        val pcm = StudioMedia.readWavWindow(wav, offset, n)
                        StudioTinyAsrNative.push(session, pcm)
                        offset += n
                        drain()
                        progress("Transcribing Japanese · TinyASR", (offset.toDouble() / samples).toFloat() * .95f)
                    }
                    check()
                    progress("Finishing TinyASR timed words", null)
                    StudioTinyAsrNative.finish(session)
                    drain()
                    check()
                    progress("TinyASR Japanese ready", 1f)
                    return result
                } finally { StudioTinyAsrNative.closeFile(session) }
            } finally { StudioTinyAsrNative.closeModel(handle) }
        } finally {
            // Unique app-private scratch only; do not delete original model files or WAV.
            runCatching { dir.deleteRecursively() }
        }
    }
}
