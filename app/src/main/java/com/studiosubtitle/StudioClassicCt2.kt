package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/** Build-specific bounded prototype; no existing Studio recipe is redirected here. */
internal object StudioClassicCt2 {
    const val maxSamples = 480_000
    data class Preview(val cues: List<Cue>, val incomplete: Boolean)
    fun interface Control { fun check() }

    val available: Boolean by lazy {
        try {
            System.loadLibrary("studiosubtitle_classic_ct2")
            true
        } catch (_: LinkageError) { false }
        catch (_: SecurityException) { false }
    }

    fun transcribeVerified(
        directory: File,
        pcm: FloatArray,
        checkCancelled: () -> Unit = {},
    ): Preview {
        require(pcm.size in 16..maxSamples) { "Classic CT2 Tiny accepts clips up to 30 seconds. Choose a shorter clip to use this preview." }
        checkCancelled()
        check(available) { "Classic CT2 Tiny is unavailable in this APK." }
        StudioClassicCt2Model.verify(directory, checkCancelled)
        checkCancelled()
        val result = nativeTranscribe(directory.absolutePath, pcm, Control(checkCancelled))
        checkCancelled()
        return parsePreview(result, pcm.size / 16)
    }

    internal fun parsePreview(bytes: ByteArray, durationMs: Int): Preview {
        fun invalid(): Nothing = throw IllegalStateException("Invalid Classic CT2 timing or subtitle data.")
        if (durationMs !in 1..30_000 || bytes.size !in 8..131_080) invalid()
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val flags = buffer.int
        val count = buffer.int
        if (flags !in 0..1 || count !in 0..64 || (count == 0 && flags == 0)) invalid()
        var lastEnd = 0
        val cues = ArrayList<Cue>(count)
        repeat(count) {
            if (buffer.remaining() < 12) invalid()
            val start = buffer.int
            val end = buffer.int
            val length = buffer.int
            if (start < lastEnd || end <= start || end > durationMs || start % 20 != 0 ||
                end % 20 != 0 || length !in 1..buffer.remaining()) invalid()
            val utf8 = buffer.slice().apply { limit(length) }
            val text = try { Charsets.UTF_8.newDecoder().decode(utf8).toString() }
                catch (_: java.nio.charset.CharacterCodingException) { invalid() }
            if (text.isBlank()) invalid()
            buffer.position(buffer.position() + length)
            cues += Cue(start.toLong(), end.toLong(), text)
            lastEnd = end
        }
        if (buffer.hasRemaining()) invalid()
        return Preview(cues, flags != 0)
    }

    private external fun nativeTranscribe(path: String, pcm: FloatArray, control: Control): ByteArray
}

/** The directory must live under app-private storage, promoted atomically and not mutated by other jobs. */
internal object StudioClassicCt2Model {
    const val revision = "d90ca5fe260221311c53c58e660288d3deb8d356"
    const val directoryName = "classic-ct2-tiny-$revision"
    data class Asset(val name: String, val bytes: Long, val sha256: String) {
        val url: String get() = "https://huggingface.co/Systran/faster-whisper-tiny/resolve/$revision/$name"
    }
    val assets: List<Asset> = listOf(
        Asset("config.json", 2_249, "a73a28cdfe1c43ccc7202fa333d1f89c202477271407ae9a7f19afa52039cac8"),
        Asset("model.bin", 75_538_270, "dcb76c6586fc06cbdac6dd21f14cfd129cc4cdd9dce19bf4ffa62e59cbe6e6d1"),
        Asset("tokenizer.json", 2_203_239, "fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab"),
        Asset("vocabulary.txt", 459_861, "34ce3fe1c5041027b3f8d42912270993f986dbc4bb34cf27f951e34a1e453913"),
    )

    fun verify(directory: File, checkCancelled: () -> Unit = {}) {
        checkCancelled()
        require(Files.isDirectory(directory.toPath(), LinkOption.NOFOLLOW_LINKS) &&
            directory.list()?.toSet() == assets.map { it.name }.toSet()) {
            "Classic CT2 Tiny model download is incomplete."
        }
        val scratch = ByteArray(64 * 1024)
        for (asset in assets) {
            checkCancelled()
            val path = File(directory, asset.name).toPath()
            require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) == asset.bytes) {
                "Classic CT2 Tiny model file is incomplete; download it again."
            }
            val digest = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                var read = 0L
                while (true) {
                    checkCancelled()
                    val n = input.read(scratch)
                    if (n < 0) break
                    read += n
                    require(read <= asset.bytes) { "Classic CT2 Tiny model file changed during verification." }
                    digest.update(scratch, 0, n)
                }
                require(read == asset.bytes) { "Classic CT2 Tiny model file is incomplete; download it again." }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            require(actual == asset.sha256) { "Classic CT2 Tiny model file failed integrity verification; download it again." }
        }
    }
}
