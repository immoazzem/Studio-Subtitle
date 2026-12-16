package com.studiosubtitle

import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID
import java.util.concurrent.CancellationException

/** Only called after the user confirms the opt-in long Classic action. */
internal object StudioClassicSileroAssets {
    const val bytes = 1_249_744L
    private const val sha = "914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9"
    private const val revision = "ed9a06cd89a93e47838f564998a6c09b655d7f43"
    private const val leaf = "silero_vad_v6.onnx"
    private const val source = "https://raw.githubusercontent.com/SYSTRAN/faster-whisper/$revision/faster_whisper/assets/$leaf"

    fun prepare(appFiles: File, checkCancelled: () -> Unit, report: (Float) -> Unit): File {
        checkCancelled()
        val root = File(appFiles, "classic-silero-models/$revision")
        check(root.isDirectory || root.mkdirs()) { "Could not open the Classic speech detection cache." }
        val destination = File(root, leaf)
        if (destination.isFile) {
            try {
                StudioSileroV6Ort.verifiedBytes(destination, checkCancelled)
                return destination
            } catch (stop: CancellationException) {
                throw stop
            } catch (_: Exception) {
                // A corrupt entry is never loaded. Replace it only after the complete new file verifies.
            }
        }
        val stage = File(root, ".download-${UUID.randomUUID()}")
        val connection = URL(source).openConnection() as HttpURLConnection
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 15_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept-Encoding", "identity")
            check(connection.responseCode == HttpURLConnection.HTTP_OK) {
                "The Classic speech detection model could not be downloaded."
            }
            connection.inputStream.use { input ->
                FileOutputStream(stage).use { output ->
                    VerifiedModelCopy.copyVerified(input, output, bytes, sha, checkCancelled) { n, _ ->
                        report((n.toDouble() / bytes).toFloat())
                    }
                    output.fd.sync()
                }
            }
            StudioSileroV6Ort.verifiedBytes(stage, checkCancelled)
            checkCancelled()
            Files.move(stage.toPath(), destination.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
            return destination
        } finally {
            connection.disconnect()
            stage.delete()
        }
    }
}
