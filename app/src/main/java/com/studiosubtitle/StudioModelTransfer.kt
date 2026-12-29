package com.studiosubtitle

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.system.ErrnoException
import java.io.File
import java.io.IOException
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
    // A positive ID belongs to Android. This marker and its per-request identity are committed
    // before the binder call, so process death on either side of enqueue is distinguishable.
    private companion object {
        const val AWAITING_ANDROID_ID = -2L
    }
    private val admission by lazy { StudioModelAdmission(context, directory) }
    private val downloads = context.getSystemService(DownloadManager::class.java)
    private val preferences = context.getSharedPreferences("studio_model_downloads_v1", Context.MODE_PRIVATE)
    private data class Row(val status: Int, val reason: Int, val bytes: Long)
    // Raised only after confirmed row/stage cleanup and journal commit, not on an unknown I/O error.
    private class ClearedTransferIssue(message: String) : IllegalStateException(message)
    data class StopOutcome(val discarded: Int, val kept: Int, val issue: String?)
    // A warm tracker handoff is the same user-selected operation. Keep its first terminal issue
    // even when that failed row was already cleared and a different sibling is still active.
    class Issues(initial: Exception? = null, private val recorded: (Exception) -> Unit = {}) {
        var first: Exception? = initial
            private set
        fun remember(e: Exception) {
            if (first == null) { first = e; recorded(e) }
        }
    }

    fun hasPending(models: List<StudioModels.Model>): Boolean = models.any { preferences.contains(it.name) }


    class ChangedScope : IllegalStateException("Studio could not safely match the previous model transfers. Existing downloads and files were left alone. Review the current models before choosing another download.")

    private fun bootCount() = runCatching { android.provider.Settings.Global.getInt(context.contentResolver,
        android.provider.Settings.Global.BOOT_COUNT, -1) }.getOrDefault(-1)

    fun sameBoot(ticket: StudioParkedDownload, now: Long) =
        ticket.boot >= 0 && ticket.boot == bootCount() && ticket.started in 0L..now

    private val parkPath = File(context.noBackupFilesDir,"studio-parked-download-v1.json")
    private val parkFile = android.util.AtomicFile(parkPath)

    // A failed SharedPreferences.commit() can still change its in-memory map. Stop authority
    // therefore lives in a dedicated, synced atomic file, read back directly from disk.
    @Synchronized fun hasParked() = parkPath.exists() || File(parkPath.path + ".bak").exists() || File(parkPath.path + ".new").exists()
    @Synchronized private fun readParkText(): String = parkFile.openRead().use { input ->
        if (input.channel.size() !in 1L..65_536L) throw ChangedScope()
        input.readBytes().toString(Charsets.UTF_8)
    }
    @Synchronized private fun writePark(text: String) {
        val data=text.toByteArray(Charsets.UTF_8)
        check(data.size in 1..65_536) { "The saved download selection is too large. Existing transfers were left alone." }
        val out=parkFile.startWrite()
        try { out.write(data); out.fd.sync(); parkFile.finishWrite(out) }
        catch (e: Exception) { parkFile.failWrite(out); throw e }
        check(readParkText() == text) { "Could not confirm the saved download choice. Reopen Studio to check it." }
    }
    @Synchronized private fun deletePark() {
        parkFile.delete()
        check(!hasParked()) { "Could not retire the saved model selection." }
    }

    fun readParked(catalog: List<StudioModels.Model>): StudioParkedDownload? {
        if (!hasParked()) return null
        return try { StudioParkedDownload.read(readParkText(),catalog) }
        catch (_: Exception) { throw ChangedScope() } // never interpret a present but unreadable receipt as legacy
    }

    private fun member(m: StudioModels.Model) = StudioParkedDownload.Member(m.name,preferences.getLong(m.name,-1L),
        preferences.getString(stageKey(m),null),preferences.getString(sourceKey(m),null),preferences.getString(repairKey(m),null))

    /** Called by the one worker before announcing that Studio is parked. Only journal metadata:
     * no hashes, transfer-row scans, writes to staged files, or new Android transfers. */
    @Synchronized fun park(models: List<StudioModels.Model>, started: Long, translation: Boolean, first: String?,
                           previous: StudioParkedDownload?): StudioParkedDownload {
        if (previous != null) {
            if (first != null) rememberParkedIssue(previous,first)
            return previous // never recapture a changed model as a member of an old operation
        }
        check(!hasParked()) { "A previous model operation still needs review. Its transfers were left alone." }
        val ticket = StudioParkedDownload(UUID.randomUUID().toString(),bootCount(),started,translation,
            models.map(::member),first,false)
        writePark(ticket.encode())
        return ticket
    }

    /** All updates merge into the latest copy. A late worker cannot rewrite another owner's choice. */
    private fun parkedObject(t: StudioParkedDownload): org.json.JSONObject {
        val obj = org.json.JSONObject(readParkText())
        if (obj.getString("owner") != t.owner) throw ChangedScope()
        return obj
    }
    @Synchronized fun rememberParkedIssue(t: StudioParkedDownload, message: String) {
        val obj=parkedObject(t)
        if (obj.isNull("issue")) writePark(obj.put("issue",message).toString())
    }
    @Synchronized fun admitParkedStop(t: StudioParkedDownload) {
        val obj=parkedObject(t)
        if (!obj.getBoolean("stop")) writePark(obj.put("stop",true).toString())
    }

    /** One worker owns the per-model journal within this app. Validate every currently tracked
     * member, before observation or destructive Stop, against the saved attempt AND DownloadProvider.
     * Missing members have settled. New attempts, even for a matching filename, are not ours. */
    fun exactMembers(t: StudioParkedDownload, models: List<StudioModels.Model>): List<StudioModels.Model> {
        parkedObject(t)
        return matchingMembers(t.members,models)
    }

    private fun matchingMembers(members: List<StudioParkedDownload.Member>, models: List<StudioModels.Model>): List<StudioModels.Model> {
        val byName=models.associateBy { it.name }
        return members.mapNotNull { saved ->
            val m=byName[saved.name] ?: throw ChangedScope()
            val current=member(m)
            if (current.row == -1L && current.stage == null && current.source == null && current.repair == null)
                return@mapNotNull null
            if (saved.row == -1L || saved.stage != current.stage || saved.source != current.source || saved.repair != current.repair ||
                (saved.row != current.row && !(saved.row == AWAITING_ANDROID_ID && saved.stage != null && current.row > 0L)))
                throw ChangedScope()
            val id=trackedId(m)
            if (id >= 0L) {
                val q=downloads.query(DownloadManager.Query().setFilterById(id)) ?: throw ChangedScope()
                q.use { c ->
                    if (c.moveToFirst()) {
                        val url=c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_URI))
                        val local=c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI))
                        val desc=c.getString(c.getColumnIndexOrThrow(DownloadManager.COLUMN_DESCRIPTION))
                        val destination = Uri.fromFile(stagedFile(m))
                        if (url != m.url || (saved.source != null && saved.source != url) ||
                            (saved.source != null && (saved.stage == null || desc != transferDescription(saved.stage))) ||
                            (!local.isNullOrEmpty() && Uri.parse(local) != destination) ||
                            (saved.source == null && local.isNullOrEmpty())) throw ChangedScope()
                        // Old positive-ID/fixed or UUID-path requests predate the source marker.
                        // Without it the exact recorded ID, current catalog URL AND local path are required.
                    } // missing OS row: the original journal/staging still belongs to the normal cleanup path
                }
            }
            m
        }
    }

    @Synchronized fun retireIfSettled(t: StudioParkedDownload, models: List<StudioModels.Model>) {
        parkedObject(t)
        if (models.none { m -> listOf(m.name,stageKey(m),sourceKey(m),repairKey(m)).any(preferences::contains) }) deletePark()
    }

    /** Only after failed-closed recovery and a fresh explicit Pipeline/translator action.
     * This abandons an unreadable receipt, not any OS row, stage, repair choice or installed file. */
    fun abandonUnusableReceipt(models: List<StudioModels.Model>) {
        // A new, explicit choice can adopt a currently provable attempt. Never send even that
        // choice through the legacy positive-ID fast path if it actually points at another model.
        matchingMembers(models.map(::member),models)
        deletePark()
    }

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
        replace: Map<String,String> = emptyMap(),
        issues: Issues = Issues(),
        checkStop: () -> Unit,
        report: (String, Float?) -> Unit
    ) {
        val worker = currentCoroutineContext()
        val checkTransfer = { worker.ensureActive(); checkStop() }
        checkTransfer()
        // A dormant observer gets no authority over an app-owned transfer.
        if (continueOnly) StudioOwnedFixtureFactory.legacyWrite(context, directory) { Unit }
        if (!continueOnly) {
            try { admission.legacy { enqueueMissing(models, replace, checkTransfer) } }
            catch (blocked: ExclusiveTransferSlot.Held) { throw blocked } // Never observe/clean a held owner as a failed enqueue.
            catch (c: CancellationException) { throw c }
            catch (e: Exception) { issues.remember(e) } // A previous enqueue may already have succeeded.
        }
        for (model in models) {
            try { observe(model, checkTransfer, report) }
            catch (c: CancellationException) { throw c }
            catch (e: Exception) {
                // Android enqueues the selected set together. A failed file must not detach the
                // observer from another running transfer or leave its complete staging file unverified.
                issues.remember(e)
                report("Download incomplete · " + label(model), null)
            }
        }
        issues.first?.let { throw it }
    }

    private suspend fun observe(model: StudioModels.Model, checkStop: () -> Unit, report: (String, Float?) -> Unit,
                                completedAtStopId: Long? = null) {
        currentCoroutineContext().ensureActive()
        checkStop()
        val destination = File(directory, model.name)
        val id = trackedId(model)
        check(completedAtStopId == null || (id >= 0 && id == completedAtStopId)) {
            "The completed model transfer changed before it could be checked. Its current file was kept."
        }
        if (id == AWAITING_ANDROID_ID)
            return finishFailure(model, id, checkStop, "Android does not list the " + label(model) + " transfer")
        if (id < 0) return
        val label = label(model)
        val staged = stagedFile(model)
        var checkLocal = true

        while (true) {
            currentCoroutineContext().ensureActive()
            checkStop()
            val row = lookup(id) ?: return finishFailure(model, id, checkStop, "Android removed the " + label + " transfer")
            // A Stop settlement is not a normal observer. Never wait for a transfer or follow a
            // different attempt; only the exact row that Android already marked successful qualifies.
            if (completedAtStopId != null && row.status != DownloadManager.STATUS_SUCCESSFUL)
                return finishFailure(model, id, checkStop, "Android no longer reports a completed " + label + " transfer")
            // Inspect an already failed/removed row first: a storage read error must not strand
            // that terminal record. Recovery of an already-published valid install still wins.
            if (checkLocal && row.status != DownloadManager.STATUS_FAILED) {
                checkLocal = false
                if (installed(model, checkStop)) return finishFailure(model, id, checkStop,
                    "The installed model changed while downloading. Its current file was kept")
            }
            when (row.status) {
                DownloadManager.STATUS_SUCCESSFUL -> {
                    report("Verifying " + label, null)
                    val installedNow = try {
                        val publish = StudioSpeechFiles.stagedPublisher(staged, model)
                        if (publish == null || !verify(staged, model, checkStop))
                            throw IOException(label + " did not pass verification")
                        checkStop()
                        val target = StudioSpeechFiles.replacementSnapshot(destination, model, null, checkStop)
                        checkStop()
                        if (target.token != null && target.token != preferences.getString(repairKey(model), null) ||
                            !target.stillCurrent()) false
                        else {
                            if (!publish(destination)) throw IOException(label + " staging changed after verification. The installed file was kept")
                            true
                        }
                    } catch (c: CancellationException) { throw c } // an observer cancellation must not cancel Android's row
                    catch (e: Exception) {
                        return finishFailure(model, id, checkStop, e.message ?: "The downloaded model could not be installed")
                    }
                    if (!installedNow) {
                        // Covers both model families and old rows without a replacement token.
                        // A verified new local copy wins. Never overwrite a different bad one.
                        return finishFailure(model, id, checkStop,
                            "The installed model changed while downloading. Its current file was kept")
                    }
                    if (model == StudioTranslationModel.file) StudioInstalledTranslation.published(destination)
                    else StudioSpeechFiles.published(destination)
                    forget(model, id, confirmRemoved = completedAtStopId != null)
                    report(label + " is ready", 1f)
                    break
                }
                DownloadManager.STATUS_FAILED -> {
                    val reason = when (row.reason) {
                        DownloadManager.ERROR_INSUFFICIENT_SPACE -> "Not enough storage"
                        DownloadManager.ERROR_CANNOT_RESUME -> "The server could not resume the interrupted transfer"
                        DownloadManager.ERROR_DEVICE_NOT_FOUND -> "Model storage is unavailable"
                        in 400..599 -> "Server returned HTTP " + row.reason
                        else -> "Android download error " + row.reason
                    }
                    return finishFailure(model, id, checkStop, reason + " for " + label)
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

    private fun enqueueMissing(models: List<StudioModels.Model>, replace: Map<String,String>, checkStop: () -> Unit) {
        val pending = models.filterNot { installed(it, checkStop) }.filter { model ->
            val prior = trackedId(model)
            if (prior == -1L) true
            else {
                val old = if (prior == AWAITING_ANDROID_ID) null else lookup(prior)
                if (old == null || old.status == DownloadManager.STATUS_FAILED) {
                    !finishUnpublished(model, prior, checkStop)
                } else {
                    // A fresh explicit choice can authorize an already-running Android row,
                    // including one started by an older app. A restored observer cannot do this.
                    if (model.name in replace) {
                        val approved = StudioSpeechFiles.replacementSnapshot(File(directory,model.name),model,replace[model.name],checkStop).token
                        check(preferences.edit().putString(repairKey(model),approved).commit()) { "Could not record the repair choice." }
                    }
                    false
                }
            }
        }
        if (pending.isEmpty()) return
        check(directory.mkdirs() || directory.isDirectory) { "Model storage is not available." }
        // StatFs already reflects bytes on disk (including installed files being repaired).
        // Reserve only future writes from live, journaled Studio requests on this volume.
        val reserved = studioBackupCatalog().sumOf { model ->
            val id = trackedId(model)
            val row = if (id >= 0) lookup(id) else null
            if (row != null && row.status in setOf(DownloadManager.STATUS_PENDING,
                    DownloadManager.STATUS_PAUSED, DownloadManager.STATUS_RUNNING))
                model.bytes - row.bytes.coerceIn(0L, model.bytes)
            else 0L
        }
        val required = pending.sumOf { it.bytes } + reserved + (32L shl 20)
        val free = StatFs(directory.path).availableBytes
        check(free >= required) {
            val deficit = required - free
            "Not enough model storage. Free at least " + (1 + (deficit - 1) / (1L shl 20)) +
                " MiB and retry. No new download was started."
        }
        pending.forEach { model ->
            checkStop()
            val before = StudioSpeechFiles.replacementSnapshot(File(directory,model.name),model,replace[model.name],checkStop).token
            if (before != null && model.name !in replace) error("This installed model needs explicit repair. Review the damaged models before replacing them.")
            // Android can finish unlinking a removed destination after remove() returns. A new
            // attempt never reuses the old row's path, even when the user immediately retries.
            val token = UUID.randomUUID().toString()
            val staged = File(directory, model.name + "." + token + ".part")
            val request = DownloadManager.Request(Uri.parse(model.url))
                .setTitle("Studio Subtitle: " + label(model))
                .setDescription(transferDescription(token))
                .setMimeType("application/octet-stream")
                .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE)
                .setDestinationUri(Uri.fromFile(staged))
            // Publish the *specific* user's choice before asking a different system service to
            // accept it. Cold recovery only looks for that request; it never issues another GET.
            check(preferences.edit().putLong(model.name, AWAITING_ANDROID_ID).putString(stageKey(model), token)
                .putString(sourceKey(model), model.url).putString(repairKey(model), before).commit()) {
                "Could not record the model download choice. No download was started."
            }
            val id = downloads.enqueue(request)
            // If this write fails (or this process dies), the durable preparation is sufficient
            // to find the existing system job without cancelling or duplicating it.
            check(preferences.edit().putLong(model.name, id).commit()) {
                "Android accepted the model download. Reopen Studio to check its progress."
            }
        }
    }

    private fun sourceKey(model: StudioModels.Model) = "request-source:" + model.name
    private fun transferDescription(token: String) = "Download continues if you leave the app. Ref: " + token

    /** The ordinary/legacy path is still one preference read. Only an interrupted enqueue scans
     * this app's DownloadManager rows on the worker. The URL or filename alone is not an ID:
     * another request can have the same URL, and a genuine failed row may have no local URI. */
    private fun trackedId(model: StudioModels.Model): Long {
        val stored = preferences.getLong(model.name, -1)
        if (stored != AWAITING_ANDROID_ID) return stored
        val token = checkNotNull(preferences.getString(stageKey(model), null)) { "Missing Android transfer reference." }
        val source = checkNotNull(preferences.getString(sourceKey(model), null)) { "Missing Android transfer source." }
        val expectedUri = Uri.fromFile(stagedFile(model)) // validates the journal's UUID/path
        val description = transferDescription(token)
        var matched: Long? = null
        checkNotNull(downloads.query(DownloadManager.Query())) { "Android Downloads did not return a transfer status." }.use { c ->
            val desc = c.getColumnIndexOrThrow(DownloadManager.COLUMN_DESCRIPTION)
            val uri = c.getColumnIndexOrThrow(DownloadManager.COLUMN_URI)
            val local = c.getColumnIndexOrThrow(DownloadManager.COLUMN_LOCAL_URI)
            val id = c.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
            while (c.moveToNext()) {
                if (c.getString(desc) != description) continue
                val destination = c.getString(local)
                check(matched == null && c.getString(uri) == source &&
                    (destination.isNullOrEmpty() || Uri.parse(destination) == expectedUri)) {
                    "Android could not uniquely identify the interrupted model transfer. The installed file was kept; no new download was started."
                }
                matched = c.getLong(id)
            }
        }
        val found = matched ?: return AWAITING_ANDROID_ID
        check(preferences.edit().putLong(model.name, found).commit()) { "Could not save the recovered Android transfer ID." }
        return found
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
        check(preferences.edit().remove(model.name).remove(stageKey(model)).remove(repairKey(model)).remove(sourceKey(model)).commit()) {
            "Could not update the model download state."
        }
    }

    private fun forget(model: StudioModels.Model, id: Long, confirmRemoved: Boolean) {
        downloads.remove(id)
        if (confirmRemoved) check(lookup(id) == null) { "Android still lists the completed model transfer." }
        clearRecord(model)
    }

    // Discard only this row's staging path. A .part from an earlier attempt can never be the
    // final filename. Confirm removal before forgetting the ID, even if Android removed it first.
    private fun removeUnpublished(model: StudioModels.Model, id: Long) {
        val staged = stagedFile(model)
        if (id != AWAITING_ANDROID_ID) {
            downloads.remove(id)
            check(lookup(id) == null) { "Android still lists the selected transfer." }
        }
        check(!staged.exists() || staged.delete() || !staged.exists()) { "The temporary file still exists." }
    }

    // Terminal cleanup can change the old file's metadata all by itself. Inspect its current
    // receipt after removing the row. Only reread an unclassified candidate, on this worker.
    // Inconclusive reads leave a local check available; they cannot authorize replacement.
    private fun classifyRetained(model: StudioModels.Model, checkStop: () -> Unit): Boolean = try {
        if (model == StudioTranslationModel.file) StudioInstalledTranslation.installedForTransfer(directory, checkStop)
        else when (StudioSpeechFiles.state(directory, model)) {
            StudioSpeechFiles.State.VERIFIED -> true
            StudioSpeechFiles.State.CANDIDATE -> installed(model, checkStop)
            else -> false
        }
    } catch (_: IOException) { false } catch (_: ErrnoException) { false }

    private fun finishUnpublished(model: StudioModels.Model, id: Long, checkStop: () -> Unit): Boolean {
        removeUnpublished(model, id)
        val ready = classifyRetained(model, checkStop)
        // If the observer is cancelled mid-check, a later observer/explicit Stop can finish it.
        clearRecord(model)
        return ready
    }

    private fun retryHint(model: StudioModels.Model): String =
        if (model == StudioTranslationModel.file) when (StudioInstalledTranslation.stateIn(directory)) {
            StudioInstalledTranslation.State.DAMAGED -> "Tap Translate to review the replacement."
            StudioInstalledTranslation.State.MISSING -> "Tap Translate to download it again."
            StudioInstalledTranslation.State.VERIFIED -> "The verified local translator was kept."
            StudioInstalledTranslation.State.UNCHECKED -> "Tap Translate to check the current local file."
        } else when (StudioSpeechFiles.state(directory, model)) {
            StudioSpeechFiles.State.DAMAGED -> "Tap Repair selected models to review the replacement."
            StudioSpeechFiles.State.MISSING -> "Tap Download selected models to try again."
            StudioSpeechFiles.State.VERIFIED -> "The verified local model was kept."
            else -> "Check local storage and try transcription again."
        }

    private fun finishFailure(model: StudioModels.Model, id: Long, checkStop: () -> Unit, reason: String) {
        if (!finishUnpublished(model, id, checkStop))
            throw ClearedTransferIssue(reason.trimEnd('.') + ". " + retryHint(model))
    }

    /** Stop unfinished rows before hashing anything. A later sibling can already be complete
     * while the normal observer is waiting on the first file. Keep it only if the existing
     * verification and destination-consent path accepts it. This worker never starts a GET. */
    suspend fun discardUnfinished(models: List<StudioModels.Model>, checking: (String) -> Unit,
                                  checkActive: () -> Unit): StopOutcome {
        StudioOwnedFixtureFactory.legacyWrite(context, directory) { Unit }
        val removed = mutableListOf<StudioModels.Model>()
        val completed = mutableListOf<Pair<StudioModels.Model, Long>>()
        var unconfirmed = 0
        for (model in models.distinctBy { it.name }) {
            try {
                val id = trackedId(model)
                if (id == -1L) continue
                if (id >= 0 && lookup(id)?.status == DownloadManager.STATUS_SUCCESSFUL) {
                    completed += model to id
                } else {
                    removeUnpublished(model, id)
                    removed += model
                }
            } catch (c: CancellationException) { throw c }
            catch (_: Exception) { unconfirmed++ } // preserve unresolved records; try every other row
        }
        for (model in removed) {
            try {
                classifyRetained(model, checkActive)
                clearRecord(model)
            } catch (c: CancellationException) { throw c }
            catch (_: Exception) { unconfirmed++ }
        }
        var kept = 0
        var issue: String? = null
        for ((model, id) in completed) {
            try {
                checkActive()
                checking("Checking completed download · " + label(model))
                observe(model, checkActive, { _, _ -> }, completedAtStopId = id)
                kept++ // the staged pin passed, or an independently verified local copy won
            } catch (c: CancellationException) { throw c }
            catch (e: ClearedTransferIssue) { if (issue == null) issue = e.message }
            catch (_: Exception) { unconfirmed++ }
        }
        check(unconfirmed == 0) {
            "Could not confirm that all selected downloads stopped. Open Pipeline and check the downloads again."
        }
        return StopOutcome(removed.size, kept, issue)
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
