package com.studiosubtitle

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive

/**
 * Android owns the transfer. This process only observes it and verifies the result.
 * Cancelling the observer or destroying the Activity does not remove the system job.
 */
internal class StudioModelTransfer(private val context: Context, private val directory: File) {
    private val downloads = context.getSystemService(DownloadManager::class.java)
    private val preferences = context.getSharedPreferences("studio_model_downloads_v1", Context.MODE_PRIVATE)
    private data class Row(val status: Int, val reason: Int, val bytes: Long)

    fun hasPending(models: List<StudioModels.Model>): Boolean = models.any { preferences.contains(it.name) }

    private fun lookup(id: Long): Row? = checkNotNull(downloads.query(DownloadManager.Query().setFilterById(id))) {
        "Android Downloads did not return a transfer status."
    }.use {
        if (!it.moveToFirst()) return@use null
        Row(it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)),
            it.getInt(it.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)),
            it.getLong(it.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)))
    }

    suspend fun fetch(
        models: List<StudioModels.Model>,
        continueOnly: Boolean,
        replace: Set<String> = emptySet(),
        checkStop: () -> Unit,
        report: (String, Float?) -> Unit
    ) {
        val worker = currentCoroutineContext()
        val checkTransfer = { worker.ensureActive(); checkStop() }
        checkTransfer()
        var firstFailure: Exception? = null
        if (!continueOnly) {
            try { enqueueMissing(models, replace, checkTransfer) }
            catch (c: CancellationException) { throw c }
            catch (e: Exception) { firstFailure = e } // A previous enqueue may already have succeeded.
        }
        for (model in models) {
            try { observe(model, checkTransfer, report) }
            catch (c: CancellationException) { throw c }
            catch (e: Exception) {
                // Android enqueues the selected set together. A failed file must not detach the
                // observer from another running transfer or leave its complete staging file unverified.
                if (firstFailure == null) firstFailure = e
                report("Download incomplete · " + label(model), null)
            }
        }
        firstFailure?.let { throw it }
    }

    private suspend fun observe(model: StudioModels.Model, checkStop: () -> Unit, report: (String, Float?) -> Unit) {
        currentCoroutineContext().ensureActive()
        checkStop()
        val destination = File(directory, model.name)
        val id = preferences.getLong(model.name, -1)
        if (id < 0) return
        if (installed(model, checkStop)) {
            forget(model, id)
            return
        }
        val label = label(model)
        val staged = stagedFile(model)

        while (true) {
            currentCoroutineContext().ensureActive()
            checkStop()
            val row = lookup(id) ?: run {
                clearRecord(model)
                error("Android removed the " + label + " transfer. Tap Download models to retry.")
            }
            when (row.status) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    report("Verifying " + label, null)
                    val publish = StudioSpeechFiles.stagedPublisher(staged,model)
                    val ok = publish != null && verify(staged, model, checkStop)
                    checkStop()
                    if (!ok) {
                        val wasRepair = model != StudioTranslationModel.file && preferences.contains(repairKey(model))
                        forget(model, id)
                        // DownloadProvider may have changed the old file's mode/ctime while
                        // transferring its sibling. Classify its present bytes; never blindly
                        // carry forward a stale rejection or advertise the invalid copy as ready.
                        if (wasRepair) installed(model,checkStop)
                        error(label + " did not pass verification. Tap Download models to retry.")
                    }
                    if (model != StudioTranslationModel.file) {
                        val now = StudioSpeechFiles.replacementToken(destination,model,checkStop)
                        if (now != null && now != preferences.getString(repairKey(model),null)) {
                            // The selected file changed after authorization, possibly during an OS download.
                            // An already-good new copy wins. A different bad one needs fresh consent.
                            val valid = installed(model, checkStop)
                            forget(model,id)
                            if (valid) return
                            error("The installed speech model changed while downloading. It was kept. Review the models before retrying.")
                        }
                    }
                    checkStop()
                    if (publish?.invoke(destination) != true) {
                        forget(model,id)
                        error(label + " staging changed after verification. The installed file was kept.")
                    }
                    if (model == StudioTranslationModel.file) StudioInstalledTranslation.published(destination)
                    else StudioSpeechFiles.published(destination)
                    forget(model, id)
                    report(label + " is ready", 1f)
                    break
                }
                DownloadManager.STATUS_FAILED -> {
                    forget(model, id)
                    val reason = when (row.reason) {
                        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough storage"
                        DownloadManager.ERROR_CANNOT_RESUME -> "The server could not resume the interrupted transfer"
                        DownloadManager.ERROR_DEVICE_NOT_FOUND -> "Model storage is unavailable"
                        in 400..599 -> "Server returned HTTP " + row.reason
                        else -> "Android download error " + row.reason
                    }
                    error(reason + " for " + label + ". Tap Download models to retry.")
                }
                DownloadManager.STATUS_PAUSED -> {
                    val why = when (row.reason) {
                        DownloadManager.PAUSED_WAITING_FOR_NETWORK -> "Waiting for network"
                        DownloadManager.PAUSED_QUEUED_FOR_WIFI -> "Waiting for Wi-Fi"
                        else -> "Waiting to retry"
                    }
                    report(why + " · " + label, modelProgress(row.bytes, model.bytes))
                }
                else -> report("Downloading " + label, modelProgress(row.bytes, model.bytes))
            }
            delay(1000)
        }
    }

    private fun label(model: StudioModels.Model) =
        when (model) {
            StudioModels.vad -> "FireRed speech detector"
            StudioTranslationModel.file -> "English translation model"
            else -> model.name.removeSuffix(".bin")
        }

    // Queue the whole explicitly requested model set while the user is here.
    // Android, not this observer, will keep both transfers alive in background.
    private fun installed(model: StudioModels.Model, checkStop: () -> Unit) =
        if (model == StudioTranslationModel.file) StudioInstalledTranslation.installedForTransfer(directory, checkStop)
        else StudioSpeechFiles.installedForTransfer(directory, model, checkStop)

    private fun enqueueMissing(models: List<StudioModels.Model>, replace: Set<String>, checkStop: () -> Unit) {
        val pending = models.filterNot { installed(it, checkStop) }.filter { model ->
            val prior = preferences.getLong(model.name, -1)
            if (prior < 0) true
            else {
                val old = lookup(prior)
                if (old == null || old.status == DownloadManager.STATUS_FAILED) {
                    forget(model, prior)
                    true
                } else {
                    // A fresh explicit choice can authorize an already-running Android row,
                    // including one started by an older app. A restored observer cannot do this.
                    if (model.name in replace && model != StudioTranslationModel.file) {
                        val approved = StudioSpeechFiles.replacementToken(File(directory,model.name),model,checkStop)
                        check(preferences.edit().putString(repairKey(model),approved).commit()) { "Could not record the repair choice." }
                    }
                    false
                }
            }
        }
        if (pending.isEmpty()) return
        check(directory.mkdirs() || directory.isDirectory) { "Model storage is not available." }
        check(StatFs(directory.path).availableBytes > pending.sumOf { it.bytes } + 32L * 1024 * 1024) {
            "Not enough space for these models."
        }
        pending.forEach { model ->
            checkStop()
            val before = if (model == StudioTranslationModel.file) null
                else StudioSpeechFiles.replacementToken(File(directory,model.name),model,checkStop)
            if (before != null && model.name !in replace) error("This installed model needs explicit repair. Review the damaged models before replacing them.")
            // Android can finish unlinking a removed destination after remove() returns. A new
            // attempt never reuses the old row's path, even when the user immediately retries.
            val token = UUID.randomUUID().toString()
            val staged = File(directory, model.name + "." + token + ".part")
            val request = DownloadManager.Request(Uri.parse(model.url))
                .setTitle("Studio Subtitle: " + label(model))
                .setDescription("Download continues if you leave the app")
                .setMimeType("application/octet-stream")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationUri(Uri.fromFile(staged))
            val id = downloads.enqueue(request)
            if (!preferences.edit().putLong(model.name, id).putString(stageKey(model), token)
                    .putString(repairKey(model), before).commit()) {
                downloads.remove(id)
                error("Could not save the model download state.")
            }
        }
    }

    private fun repairKey(model: StudioModels.Model) = "replace:" + model.name
    private fun stageKey(model: StudioModels.Model) = "stage:" + model.name
    private fun stagedFile(model: StudioModels.Model): File {
        // Downloads begun by previous app versions use the old fixed .part name.
        val token = preferences.getString(stageKey(model), null)
            ?: return File(directory, model.name + ".part")
        check(runCatching { UUID.fromString(token).toString() == token }.getOrDefault(false)) {
            "The staged model file could not be identified safely."
        }
        return File(directory, model.name + "." + token + ".part")
    }

    private fun clearRecord(model: StudioModels.Model) {
        check(preferences.edit().remove(model.name).remove(stageKey(model)).remove(repairKey(model)).commit()) {
            "Could not update the model download state."
        }
    }

    private fun forget(model: StudioModels.Model, id: Long) {
        downloads.remove(id)
        clearRecord(model)
    }

    /** Only called by the single transfer worker after an explicit stop. Never cancel on Activity lifecycle. */
    fun discardUnfinished(models: List<StudioModels.Model>): Int {
        var discarded = 0
        var unconfirmed = 0
        for (model in models.distinctBy { it.name }) {
            val id = preferences.getLong(model.name, -1)
            if (id < 0) continue
            try {
                val staged = stagedFile(model)
                downloads.remove(id)
                check(lookup(id) == null) { "Android still lists the selected transfer." }
                // The verified filename is never passed to remove/delete.
                check(!staged.exists() || staged.delete() || !staged.exists()) { "The temporary file still exists." }
                clearRecord(model)
                discarded++
            } catch (_: Exception) { unconfirmed++ } // try all other selected rows; retain failed records for retry
        }
        check(unconfirmed == 0) {
            "Could not confirm that all selected downloads stopped. Open Pipeline and check the downloads again."
        }
        return discarded
    }

    private suspend fun verify(path: File, model: StudioModels.Model, checkStop: () -> Unit): Boolean {
        if (!path.isFile || path.length() != model.bytes) return false
        val sha = MessageDigest.getInstance("SHA-256")
        path.inputStream().buffered().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                currentCoroutineContext().ensureActive()
                checkStop()
                val n = input.read(buffer)
                if (n < 0) break
                sha.update(buffer, 0, n)
            }
        }
        return sha.digest().joinToString("") { "%02x".format(it) } == model.sha
    }
}

internal fun modelProgress(bytes: Long, expected: Long): Float? =
    if (expected <= 0L || bytes < 0L) null else (bytes.toDouble() / expected.toDouble()).coerceIn(0.0, 1.0).toFloat()
