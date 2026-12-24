package com.studiosubtitle

import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID
import java.util.concurrent.CancellationException

/** Only complete verified revision bundles are published into app-private storage. */
internal object StudioClassicPreviewAssets {
    data class DownloadAsset(val name: String, val bytes: Long, val sha256: String, val url: String)
    data class BundleSpec(val directoryName: String, val label: String, val assets: List<DownloadAsset>) {
        fun verify(directory: File, cancel: () -> Unit) = StudioClassicBundleContract.verify(
            directory, assets.map { StudioClassicBundleContract.Asset(it.name, it.bytes, it.sha256) }, label, cancel)
    }
    val tiny = BundleSpec(StudioClassicCt2Model.directoryName, "Classic CT2 Tiny",
        StudioClassicCt2Model.assets.map { DownloadAsset(it.name, it.bytes, it.sha256, it.url) })
    val balanced = BundleSpec(StudioClassicBalancedModel.directoryName, "Classic Balanced large-v2",
        StudioClassicBalancedModel.assets.map { DownloadAsset(it.name, it.bytes, it.sha256, it.url) })
    private val publishLock = Any()

    // Existing app callers remain Tiny; Balanced preparation is QA-only until native load is verified.
    fun prepare(appFiles: File, checkCancelled: () -> Unit, report: (Float) -> Unit): File =
        prepareBundle(appFiles, tiny, checkCancelled, report, ::withHttpsInput)
    fun prepareBalancedForQa(appFiles: File, checkCancelled: () -> Unit, report: (Float) -> Unit): File =
        prepareBundle(appFiles, balanced, checkCancelled, report, ::withHttpsInput)

    internal fun prepareBundle(appFiles: File, spec: BundleSpec, checkCancelled: () -> Unit,
        report: (Float) -> Unit, withInput: (DownloadAsset, (InputStream) -> Unit) -> Unit): File {
        checkCancelled()
        fun safeName(s: String) = s.isNotEmpty() && s != "." && s != ".." && '/' !in s && '\\' !in s
        require(safeName(spec.directoryName) && spec.assets.isNotEmpty() &&
            spec.assets.all { safeName(it.name) && it.bytes > 0 } && spec.assets.map { it.name }.toSet().size == spec.assets.size)
        val root = File(appFiles, "classic-preview-models")
        check(root.isDirectory || root.mkdirs() || root.isDirectory) { "Could not open the Classic preview model cache." }
        val destination = File(root, spec.directoryName)
        fun validDestination(): Boolean {
            checkCancelled()
            if (!destination.isDirectory) return false
            return try { spec.verify(destination, checkCancelled); true }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { false }
        }
        synchronized(publishLock) {
            if (validDestination()) return destination
            // Avoid a large redundant download if a job already owns this entry.
            // This preflight is advisory; actual publication acquires again.
            StudioClassicCacheLease.mutate(destination,checkCancelled) {}
        }
        val stage = File(root, ".partial-${spec.directoryName}-${UUID.randomUUID()}")
        check(stage.mkdir()) { "Could not stage the Classic preview model." }
        try {
            val expected = spec.assets.fold(0L) { total, asset -> Math.addExact(total, asset.bytes) }
            var previous = 0L
            for (asset in spec.assets) {
                checkCancelled()
                withInput(asset) { input ->
                    FileOutputStream(File(stage, asset.name)).use { output ->
                        VerifiedModelCopy.copyVerified(input, output, asset.bytes, asset.sha256, checkCancelled) { n, _ ->
                            report(((previous + n).toDouble() / expected).toFloat())
                        }
                        output.fd.sync()
                    }
                }
                previous += asset.bytes
            }
            checkCancelled()
            spec.verify(stage, checkCancelled)
            synchronized(publishLock) {
                checkCancelled()
                // Another job may have published a valid copy while this stage was being downloaded.
                if (validDestination()) return destination
                checkCancelled()
                return StudioClassicCacheLease.mutate(destination,checkCancelled) {
                    val path = destination.toPath()
                    if (Files.isSymbolicLink(path)) Files.delete(path)
                    else check(!destination.exists() || destination.deleteRecursively()) { "Could not replace a corrupt ${spec.label} cache." }
                    Files.move(stage.toPath(), path, StandardCopyOption.ATOMIC_MOVE)
                    destination
                }
            }
        } finally { stage.deleteRecursively() }
    }

    private fun withHttpsInput(asset: DownloadAsset, consume: (InputStream) -> Unit) {
        val url = URL(asset.url)
        check(url.protocol == "https" && url.host == "huggingface.co")
        val connection = url.openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept-Encoding", "identity")
            check(connection.responseCode == HttpURLConnection.HTTP_OK && connection.url.protocol == "https") {
                "The Classic model could not be downloaded."
            }
            connection.inputStream.use(consume)
        } finally { connection.disconnect() }
    }

    fun validCues(cues: List<Cue>, samples: Long): Boolean {
        val durationMs = samples / 16
        var previousEnd = 0L
        for (cue in cues) {
            if (cue.startMs < previousEnd || cue.endMs <= cue.startMs || cue.endMs > durationMs || cue.text.isBlank()) return false
            previousEnd = cue.endMs
        }
        return true
    }
}

