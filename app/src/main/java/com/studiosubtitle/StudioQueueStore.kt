package com.studiosubtitle

import android.content.Context
import android.net.Uri
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

internal enum class StudioQueueMode(val display: String) {
    VIDEO("Video → Subtitles"), AUDIO("Audio → Subtitles")
}
internal enum class StudioQueueStatus { QUEUED, RUNNING, COMPLETE, FAILED, INTERRUPTED }

internal data class StudioQueueEntry(
    val id: String,
    val uri: Uri,
    val title: String,
    val mode: StudioQueueMode,
    val status: StudioQueueStatus,
    val createdAt: Long,
    val updatedAt: Long,
    val error: String? = null,
    val projectId: String? = null,
    val attempts: Int = 0,
    // The source revision selected on the first attempt. Not a completion receipt.
    val recoveryProjectId: String? = null,
)

/** Own one instance per app process. Entries use the exact URI granted by the document picker. */
internal class StudioQueueStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("studio_batch_queue_v1", Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val initial = readEntries()
    private val state = MutableStateFlow(initial.map { entry ->
        if (entry.status == StudioQueueStatus.RUNNING) {
            entry.copy(status = StudioQueueStatus.INTERRUPTED, error = "Processing stopped before this file finished.")
        } else entry
    })
    val entries = state.asStateFlow()

    suspend fun enqueue(uri: Uri, title: String, mode: StudioQueueMode): StudioQueueEntry {
        require(uri.scheme == "content") { "Choose this file with Android's document picker." }
        val now = System.currentTimeMillis()
        val entry = StudioQueueEntry(UUID.randomUUID().toString(), uri, title.trim().take(350).ifBlank { "Untitled file" },
            mode, StudioQueueStatus.QUEUED, now, now)
        return change { existing -> (existing + entry) to entry }
    }

    suspend fun claimNext(): StudioQueueEntry? = change { existing ->
        if (existing.any { it.status == StudioQueueStatus.RUNNING }) return@change existing to null
        val next = existing.firstOrNull { it.status == StudioQueueStatus.QUEUED } ?: return@change existing to null
        val claimed = next.copy(status = StudioQueueStatus.RUNNING, updatedAt = System.currentTimeMillis(),
            error = null, projectId = null, attempts = next.attempts + 1)
        existing.map { if (it.id == claimed.id) claimed else it } to claimed
    }

    /** Commit the prepared project identity before extraction/recognition can begin. It survives
     * Stop, process death and Retry; only complete() can publish the separate Open subtitles ID. */
    suspend fun bindProject(id: String, projectId: String): Unit = change { rows ->
        val row = rows.single { it.id == id }
        check(row.status == StudioQueueStatus.RUNNING && (row.recoveryProjectId == null || row.recoveryProjectId == projectId)) {
            "The queue item changed before its project could be saved."
        }
        rows.map { if (it.id == id) it.copy(recoveryProjectId = projectId) else it } to Unit
    }

    suspend fun complete(id: String, projectId: String?) =
        finish(id, StudioQueueStatus.COMPLETE, projectId, null)

    suspend fun fail(id: String, error: String) =
        finish(id, StudioQueueStatus.FAILED, null, error.trim().take(750).ifBlank { "This file couldn’t be processed." })

    suspend fun interrupt(id: String) =
        finish(id, StudioQueueStatus.INTERRUPTED, null, "Stopped before this file finished. Retry to run it again.")

    suspend fun retry(id: String): Unit = change { old ->
        val entry = old.firstOrNull { it.id == id && it.status in setOf(StudioQueueStatus.FAILED, StudioQueueStatus.INTERRUPTED) }
        if (entry == null) old to Unit else (old.filterNot { it.id == id } + entry.copy(
            status = StudioQueueStatus.QUEUED, updatedAt = System.currentTimeMillis(), error = null, projectId = null
        )) to Unit
    }

    suspend fun remove(id: String): Unit = change { old ->
        old.filterNot { it.id == id && it.status == StudioQueueStatus.QUEUED } to Unit
    }

    private suspend fun finish(id: String, status: StudioQueueStatus, projectId: String?, error: String?): Unit =
        change { old ->
            old.map {
                if (it.id != id || it.status != StudioQueueStatus.RUNNING) it else it.copy(
                    status = status, updatedAt = System.currentTimeMillis(), projectId = projectId, error = error,
                )
            } to Unit
        }

    private suspend fun <T> change(transform: (List<StudioQueueEntry>) -> Pair<List<StudioQueueEntry>, T>): T =
        withContext(Dispatchers.IO) {
            lock.withLock {
                val old = state.value
                val (next, output) = transform(old)
                if (next != old) {
                    val json = JSONArray()
                    next.forEach { json.put(it.toJson()) }
                    check(preferences.edit().putString("entries", json.toString()).commit()) {
                        "Couldn’t save the queue. Check available storage."
                    }
                    state.value = next
                }
                output
            }
        }

    private fun readEntries(): List<StudioQueueEntry> = runCatching {
        val json = JSONArray(preferences.getString("entries", "[]") ?: "[]")
        (0 until json.length()).mapNotNull { index ->
            runCatching {
                val e = json.getJSONObject(index)
                StudioQueueEntry(e.getString("id"), Uri.parse(e.getString("uri")), e.getString("title"),
                    StudioQueueMode.valueOf(e.getString("mode")), StudioQueueStatus.valueOf(e.getString("status")),
                    e.getLong("createdAt"), e.getLong("updatedAt"),
                    if (e.isNull("error")) null else e.getString("error"),
                    if (e.isNull("projectId")) null else e.getString("projectId"), e.optInt("attempts"),
                    if (e.isNull("recoveryProjectId")) null else e.getString("recoveryProjectId"))
            }.getOrNull()
        }
    }.getOrDefault(emptyList())

    private fun StudioQueueEntry.toJson() = JSONObject().apply {
        put("id", id); put("uri", uri.toString()); put("title", title); put("mode", mode.name); put("status", status.name)
        put("createdAt", createdAt); put("updatedAt", updatedAt); put("error", error ?: JSONObject.NULL)
        put("projectId", projectId ?: JSONObject.NULL); put("attempts", attempts)
        recoveryProjectId?.let { put("recoveryProjectId", it) }
    }
}
