package com.studiosubtitle

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.CancellationException

/** Revision-scoped complete bundle; only a fully verified staging directory is published. */
internal object StudioClassicPreviewAssets {
    fun prepare(appFiles: File, checkCancelled: () -> Unit, report: (Float) -> Unit): File {
        checkCancelled()
        val root = File(appFiles, "classic-preview-models")
        check(root.isDirectory || root.mkdirs()) { "Could not open the Classic preview model cache." }
        val destination = File(root, StudioClassicCt2Model.directoryName)
        if (destination.isDirectory) {
            try {
                StudioClassicCt2Model.verify(destination, checkCancelled)
                return destination
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // Never load incomplete or modified bytes; download a fresh verified bundle below.
            }
        }
        val stage = File(root, ".partial-${UUID.randomUUID()}")
        check(stage.mkdir()) { "Could not stage the Classic preview model." }
        try {
            val expected = StudioClassicCt2Model.assets.sumOf { it.bytes }
            var previous = 0L
            for (asset in StudioClassicCt2Model.assets) {
                checkCancelled()
                val url = URL(asset.url)
                check(url.protocol == "https" && url.host == "huggingface.co")
                val connection = url.openConnection() as HttpURLConnection
                try {
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 15_000
                    connection.setRequestProperty("Accept-Encoding", "identity")
                    check(connection.responseCode == HttpURLConnection.HTTP_OK && connection.url.protocol == "https") {
                        "The Classic Tiny model could not be downloaded."
                    }
                    connection.inputStream.use { input ->
                        FileOutputStream(File(stage, asset.name)).use { output ->
                            VerifiedModelCopy.copyVerified(input, output, asset.bytes, asset.sha256, checkCancelled) { n, _ ->
                                report(((previous + n).toDouble() / expected).toFloat())
                            }
                            output.fd.sync()
                        }
                    }
                    previous += asset.bytes
                } finally { connection.disconnect() }
            }
            checkCancelled()
            StudioClassicCt2Model.verify(stage, checkCancelled)
            checkCancelled()
            check(!destination.exists() || destination.deleteRecursively()) { "Could not replace a corrupt Classic Tiny cache." }
            check(stage.renameTo(destination)) { "Could not publish the verified Classic Tiny model." }
            return destination
        } finally {
            stage.deleteRecursively()
        }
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
