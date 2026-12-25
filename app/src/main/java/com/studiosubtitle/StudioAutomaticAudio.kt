package com.studiosubtitle

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.util.Locale

private val mediaExtensions = setOf("mp4", "mkv", "mov", "avi", "webm", "m4v", "ts", "mts", "m2ts", "mpeg", "mpg",
    "wmv", "flv", "3gp", "3g2", "ogv", "vob", "asf", "mxf", "rm", "rmvb", "wav", "wave", "mp3", "m4a", "aac",
    "flac", "ogg", "oga", "opus", "wma", "aif", "aiff", "alac", "amr", "ac3", "eac3", "caf")

internal fun studioAudioExportName(source: String?): String {
    val cleaned = source.orEmpty().trim().map { c ->
        if (c.isISOControl() || c in "/\\:*?\"<>|") '_' else c
    }.joinToString("")
    val suffix = cleaned.substringAfterLast('.', "").lowercase(Locale.ROOT)
    val stem = (if (suffix in mediaExtensions) cleaned.substringBeforeLast('.') else cleaned)
        .trim().trimEnd('.').ifBlank { "studio-audio" }
    // FAT-style filename limits are in bytes. Preserve Unicode code points and spare room for collision suffixes.
    val out = StringBuilder()
    var bytes = 0
    var i = 0
    while (i < stem.length) {
        val cp = Character.codePointAt(stem, i)
        val unit = String(Character.toChars(cp))
        val size = unit.toByteArray(Charsets.UTF_8).size
        if (bytes + size > 230) break
        out.append(unit)
        i += Character.charCount(cp)
        bytes += size
    }
    return out.toString().trimEnd('.', ' ').ifBlank { "studio-audio" } + ".wav"
}

@RequiresApi(Build.VERSION_CODES.Q)
internal class StudioAutomaticAudio(private val context: Context) {
    private val resolver get() = context.contentResolver
    private val receipts get() = context.getSharedPreferences("extracted_audio_receipts", Context.MODE_PRIVATE)
    private val relativePath = Environment.DIRECTORY_MUSIC + "/Studio Subtitle/"

    data class Export(val name: String, val reused: Boolean)
    private data class Row(val name: String, val pending: Boolean, val bytes: Long)

    // Keep an explicit deletion across app/process restarts. A missing previously owned
    // row is also respected: a file removed in the Music app must not reappear on ASR retry.
    fun shouldAutoSave(projectId: String): Boolean {
        if (receipts.getBoolean("$projectId:deleted", false)) return false
        val previous = receipts.getString(projectId, null) ?: return true
        return row(Uri.parse(previous)) != null
    }

    fun save(projectId: String, source: File, sourceName: String, checkCancelled: () -> Unit,
        progress: (Float) -> Unit): Export {
        val total = source.length()
        check(source.isFile && total > 44) { "No complete audio to save." }
        checkCancelled()
        val suggested = studioAudioExportName(sourceName)
        val previous = receipts.getString(projectId, null)?.let(Uri::parse)
        if (previous != null) {
            val row = row(previous)
            if (row != null && !row.pending && row.bytes == total) {
                if (receipts.contains("$projectId:deleted"))
                    check(receipts.edit().remove("$projectId:deleted").commit()) { "Could not record the WAV save." }
                return Export(row.name, true)
            }
            // After process death only our own incomplete MediaStore row is safe to clean up.
            if (row?.pending == true) runCatching { resolver.delete(previous, null, null) }
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, suggested)
            put(MediaStore.MediaColumns.MIME_TYPE, "audio/wav")
            put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), values)
            ?: error("Could not create the WAV in Music.")
        var published = false
        try {
            check(receipts.edit().putString(projectId, uri.toString()).commit()) { "Could not record the new WAV export." }
            var copied = 0L
            var last = -1
            resolver.openOutputStream(uri, "wt")?.buffered()?.use { dest ->
                source.inputStream().buffered().use { input ->
                    val buffer = ByteArray(128 * 1024)
                    while (true) {
                        checkCancelled()
                        val n = input.read(buffer)
                        if (n < 0) break
                        dest.write(buffer, 0, n)
                        copied += n
                        val percent = (copied * 100 / total).toInt().coerceIn(0, 100)
                        if (percent != last) { last = percent; progress(percent / 100f) }
                    }
                }
            } ?: error("Could not open the WAV export.")
            check(copied == total && source.length() == total) { "The recovery audio changed during export." }
            checkCancelled()
            val ready = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
            check(resolver.update(uri, ready, null, null) == 1) { "Could not finish saving the WAV." }
            published = true
            // Even if persisting this acknowledgement fails, do not remove a published file.
            if (receipts.contains("$projectId:deleted"))
                check(receipts.edit().remove("$projectId:deleted").commit()) { "Could not record the WAV save." }
            return Export(row(uri)?.name ?: suggested, false)
        } finally {
            if (!published) {
                runCatching { resolver.delete(uri, null, null) }
                receipts.edit().remove(projectId).commit()
            }
        }
    }

    fun savedName(projectId: String): String? = receipts.getString(projectId, null)?.let(Uri::parse)
        ?.let { runCatching { row(it) }.getOrNull() }?.takeIf { !it.pending && it.bytes > 44 }?.name

    fun deleteSaved(projectId: String) {
        val uri = receipts.getString(projectId, null)?.let(Uri::parse) ?: return
        // Record the user's intent *before* deletion: a kill between the two stores
        // must not let an automatic transcription retry recreate an explicitly deleted file.
        check(receipts.edit().putBoolean("$projectId:deleted", true).commit()) { "Could not record the deletion." }
        if (row(uri) != null) check(resolver.delete(uri, null, null) == 1) { "Could not delete the saved WAV." }
        check(receipts.edit().remove(projectId).commit()) { "Could not clear the saved WAV receipt." }
    }

    private fun row(uri: Uri): Row? {
        val cursor = resolver.query(uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.IS_PENDING,
            MediaStore.MediaColumns.SIZE), null, null, null) ?: error("Could not check the saved WAV in Music.")
        return cursor.use { c ->
            if (c.moveToFirst()) Row(c.getString(0).orEmpty().ifBlank { "studio-audio.wav" }, c.getInt(1) != 0, c.getLong(2))
            else null
        }
    }
}
