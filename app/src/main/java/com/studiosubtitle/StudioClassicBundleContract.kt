package com.studiosubtitle

import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/** Shared verifier. The caller supplies one fixed manifest; never probes another checkpoint on failure. */
internal object StudioClassicBundleContract {
    data class Asset(val name: String, val bytes: Long, val sha256: String)
    fun verify(directory: File, assets: List<Asset>, label: String, checkCancelled: () -> Unit = {}) {
        checkCancelled()
        require(Files.isDirectory(directory.toPath(), LinkOption.NOFOLLOW_LINKS) &&
            directory.list()?.toSet() == assets.map { it.name }.toSet()) { "$label model download is incomplete." }
        val scratch = ByteArray(64 * 1024)
        for (asset in assets) {
            checkCancelled()
            val path = File(directory, asset.name).toPath()
            require(Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) && Files.size(path) == asset.bytes) {
                "$label model file is incomplete; download it again."
            }
            val digest = MessageDigest.getInstance("SHA-256")
            Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                var read = 0L
                while (true) {
                    checkCancelled()
                    val n = input.read(scratch)
                    if (n < 0) break
                    read += n
                    require(read <= asset.bytes) { "$label model file changed during verification." }
                    digest.update(scratch, 0, n)
                }
                require(read == asset.bytes) { "$label model file is incomplete; download it again." }
            }
            val actual = digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
            require(actual == asset.sha256) { "$label model file failed integrity verification; download it again." }
        }
    }
}

/** Isolated future Balanced checkpoint, not selectable and no Tiny fallback. */
internal object StudioClassicBalancedModel {
    const val revision = "f0fe81560cb8b68660e564f55dd99207059c092e"
    const val directoryName = "classic-ct2-large-v2-$revision"
    data class Asset(val name: String, val bytes: Long, val sha256: String) {
        val url: String get() = "https://huggingface.co/Systran/faster-whisper-large-v2/resolve/$revision/$name"
    }
    val assets = listOf(
        Asset("config.json", 2_796, "d86b7a7664a12559d644aa210a32ce9a7e03913e794b7ea4fb7182de69e273a7"),
        Asset("model.bin", 3_086_912_962, "bf2a9746382e1aa7ffff6b3a0d137ed9edbd9670c3b87e5d35f5e85e70d0333a"),
        Asset("tokenizer.json", 2_203_239, "fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab"),
        Asset("vocabulary.txt", 459_861, "34ce3fe1c5041027b3f8d42912270993f986dbc4bb34cf27f951e34a1e453913"),
    )
    fun verify(directory: File, checkCancelled: () -> Unit = {}) = StudioClassicBundleContract.verify(
        directory, assets.map { StudioClassicBundleContract.Asset(it.name, it.bytes, it.sha256) },
        "Classic Balanced large-v2", checkCancelled)
}
