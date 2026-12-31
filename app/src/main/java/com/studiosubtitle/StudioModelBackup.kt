package com.studiosubtitle

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.DocumentsContract
import android.provider.OpenableColumns
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

internal fun studioBackupCatalog(): List<StudioModels.Model> =
    (StudioPreset.allFiles + StudioTranslationModel.file).distinctBy { it.name }

/** A user-chosen folder is outside Android's app-specific, uninstallable files. */
internal class StudioModelBackup(private val context: Context, private val store: StudioStore) {
    private val resolver get() = context.contentResolver

    fun installed(): List<StudioBackupAsset> = studioBackupCatalog().mapNotNull { model ->
        if (!StudioModels.isReady(store.modelLocations(listOf(model)), model)) return@mapNotNull null
        val label = when (model) {
            StudioModels.vad -> "FireRed speech detector"
            StudioTinyAsrModels.vad -> "TinyASR · Silero VAD"
            StudioModels.whisperSeg -> "WhisperSeg speech detector"
            StudioModels.japaneseAligner -> "Japanese forced alignment"
            StudioModels.whisperTimer -> "Whisper Small timing model"
            StudioTranslationModel.file -> "English translation · " + StudioTranslationModel.label
            else -> StudioPreset.entries.firstOrNull { it.model == model }?.let { it.label + " · " + it.format }
                ?: model.name
        }
        StudioBackupAsset(model.name, label, model.name, model.bytes)
    }

    fun saveToFolder(key: String, folder: Uri, checkCancelled: () -> Unit,
        progress: (Long, Long) -> Unit): String {
        val model = studioBackupCatalog().firstOrNull { it.name == key } ?: error("Unknown model.")
        val source = File(store.modelLocations(listOf(model)), model.name)
        check(source.isFile && source.length() == model.bytes) { "This model is not ready. Verify or download it first." }
        checkCancelled()
        val parentId = DocumentsContract.getTreeDocumentId(folder)
        val parent = DocumentsContract.buildDocumentUriUsingTree(folder, parentId)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, parentId)
        val names: Set<String> = resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME),
            null, null, null)?.use { cursor ->
            buildSet<String> {
                while (cursor.moveToNext()) cursor.getString(0)?.let { add(it.lowercase(Locale.ROOT)) }
            }
        } ?: error("Could not list the chosen folder. Try a local folder.")
        // Do not overwrite an existing backup. Keep the original extension for later restore.
        val base = model.name.substringBeforeLast('.')
        val ext = model.name.substringAfterLast('.', "")
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
        var name = model.name
        var copy = 0
        while (name.lowercase(Locale.ROOT) in names) {
            copy++
            name = "$base-$stamp-$copy.$ext"
        }
        checkCancelled()
        val staged = DocumentsContract.createDocument(resolver, parent, "application/octet-stream",
            "studio-model-${UUID.randomUUID()}.partial") ?: error("Cannot write to this backup folder.")
        var published = false
        try {
            resolver.openOutputStream(staged, "wt")?.buffered()?.use { output ->
                source.inputStream().buffered().use { input ->
                    VerifiedModelCopy.copyVerified(input, output, model.bytes, model.sha, checkCancelled, progress)
                }
            } ?: error("Could not open the backup file for writing.")
            checkCancelled()
            val done = try { DocumentsContract.renameDocument(resolver, staged, name) }
                catch (_: UnsupportedOperationException) { null }
                ?: error("This folder cannot finish a verified backup. Choose a local folder.")
            published = true
            return runCatching { documentName(done) }.getOrNull() ?: name
        } finally {
            // Only the document we just created is eligible for cleanup.
            if (!published) runCatching { DocumentsContract.deleteDocument(resolver, staged) }
        }
    }

    fun restore(uri: Uri, checkCancelled: () -> Unit, progress: (Long, Long?) -> Unit): StudioModels.Model {
        val catalog = studioBackupCatalog()
        val size = documentSize(uri)
        val name = documentName(uri)
        val named = name?.let { value -> catalog.filter { it.name.equals(value, ignoreCase = true) } }.orEmpty()
        // Renamed local backups still work by exact byte count plus digest. Providers
        // without a size must expose the canonical official filename to bound the read.
        val candidates = if (size != null) catalog.filter { it.bytes == size } else named
        check(candidates.isNotEmpty()) { "This file does not match a supported model size or name." }
        val maximum = candidates.maxOf { it.bytes }
        check(store.models.isDirectory || store.models.mkdirs()) { "Model storage is unavailable." }
        check(StatFs(store.models.absolutePath).availableBytes >= maximum + 16L * 1024 * 1024) {
            "Not enough space to restore this model."
        }
        checkCancelled()
        val staged = File.createTempFile(".studio-model-restore-", ".partial", store.models)
        try {
            val result = resolver.openInputStream(uri)?.buffered()?.use { input ->
                FileOutputStream(staged).use { disk ->
                    val output = disk.buffered()
                    val fingerprint = VerifiedModelCopy.copyBounded(input, output, maximum, checkCancelled) { bytes, _ ->
                        progress(bytes, size)
                    }
                    output.flush()
                    disk.fd.sync()
                    fingerprint
                }
            } ?: error("Android could not read this model file.")
            val model = candidates.firstOrNull { it.bytes == result.bytes && it.sha.equals(result.sha256, ignoreCase = true) }
                ?: error("This backup failed model verification. The installed copy was not changed.")
            checkCancelled()
            // Both paths live in the same app-managed directory; never install a partial copy.
            check(staged.renameTo(File(store.models, model.name))) { "Could not install the verified model." }
            return model
        } finally {
            if (staged.exists()) staged.delete()
        }
    }

    fun cleanInterruptedRestore() {
        store.models.listFiles()?.forEach { file ->
            if (file.name.startsWith(".studio-model-restore-") && file.name.endsWith(".partial")) file.delete()
        }
    }

    private fun documentName(uri: Uri): String? =
        resolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getString(0) else null
        }

    private fun documentSize(uri: Uri): Long? =
        resolver.query(uri, arrayOf(OpenableColumns.SIZE), null, null, null)?.use {
            if (it.moveToFirst() && !it.isNull(0)) it.getLong(0).takeIf { n -> n > 0 } else null
        }
}
