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
internal class StudioModelBackup(private val context: Context, private val store: StudioStore,
    private val catalog: List<StudioModels.Model> = studioBackupCatalog()) {
    private val resolver get() = context.contentResolver

    fun installed(): List<StudioBackupAsset> = catalog.mapNotNull { model ->
        val dir = store.modelLocations(listOf(model))
        // A legacy/just-installed text model can still be backed up before its first
        // translation. The actual backup streams and checks its pin before publication.
        if (!(if (model == StudioTranslationModel.file) StudioInstalledTranslation.canCheck(dir)
              else StudioSpeechFiles.checkable(StudioSpeechFiles.state(dir,model)))) return@mapNotNull null
        val label = when (model) {
            StudioModels.vad -> "FireRed speech detector"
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
        val model = catalog.firstOrNull { it.name == key } ?: error("Unknown model.")
        val source = File(store.modelLocations(listOf(model)), model.name)
        check(source.isFile && source.length() == model.bytes) { "This model is not ready. Verify or download it first." }
        checkCancelled()
        val parentId = DocumentsContract.getTreeDocumentId(folder)
        val parent = DocumentsContract.buildDocumentUriUsingTree(folder, parentId)
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(folder, parentId)
        fun listChildren(): Map<String, String> =
            resolver.query(children, arrayOf(DocumentsContract.Document.COLUMN_DOCUMENT_ID,
                DocumentsContract.Document.COLUMN_DISPLAY_NAME), null, null, null)?.use { cursor ->
                buildMap {
                    while (cursor.moveToNext()) {
                        val id = cursor.getString(0) ?: error("The folder did not identify its files.")
                        val display = cursor.getString(1) ?: error("The folder did not identify its file names.")
                        put(id, display)
                    }
                }
            } ?: error("Could not list the chosen folder. Try a local folder.")
        val existing = listChildren().toMutableMap()
        fun idInsideFolder(uri: Uri): String? {
            if (uri.scheme != folder.scheme || uri.authority != folder.authority) return null
            return runCatching {
                if (DocumentsContract.isTreeUri(uri) && DocumentsContract.getTreeDocumentId(uri) != parentId) null
                else DocumentsContract.getDocumentId(uri).takeIf { it.isNotEmpty() && it != parentId }
            }.getOrNull()
        }
        val stageName = "studio-model-${UUID.randomUUID()}.partial"
        val staged = DocumentsContract.createDocument(resolver, parent, "application/octet-stream",
            stageName) ?: error("Cannot write to this backup folder.")
        val stageId = idInsideFolder(staged)
        check(stageId != null && stageId !in existing) { "The folder did not create a new backup file. No existing file was opened." }
        val createdName = listChildren()[stageId]
        check(createdName == stageName || createdName?.startsWith("$stageName.") == true) {
            "The new backup could not be identified in the chosen folder. No existing file was opened."
        }
        var owned = staged
        var verified = false
        var requestedName = model.name
        try {
            val done = VerifiedModelBackupReceipt.save(model.bytes,model.sha,
                readInstalled = { source.inputStream() },
                writeStaged = { resolver.openOutputStream(staged,"wt") ?: error("Could not open the new backup for writing.") },
                publish = {
                    // Re-list after the potentially long copy: don't rename over a new sibling.
                    val current = listChildren()
                    check(stageId in current) { "The new backup is no longer in the selected folder." }
                    existing.putAll(current.filterKeys { it != stageId })
                    val names = existing.values.mapTo(hashSetOf()) { it.lowercase(Locale.ROOT) }
                    val base = model.name.substringBeforeLast('.')
                    val ext = model.name.substringAfterLast('.', "")
                    val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(Date())
                    var copy = 0
                    while (requestedName.lowercase(Locale.ROOT) in names) {
                        requestedName = "$base-$stamp-${++copy}" + if (ext.isEmpty()) "" else ".$ext"
                    }
                    checkCancelled()
                    val finalUri = try { DocumentsContract.renameDocument(resolver, staged, requestedName) }
                        catch (_: UnsupportedOperationException) { null }
                        ?: error("This folder cannot finish a verified backup. Choose a local folder.")
                    val finalId = idInsideFolder(finalUri)
                    check(finalId != null && finalId !in existing && finalId in listChildren()) {
                        "The folder returned an unexpected existing file. The backup was not verified."
                    }
                    // Some providers return a new URI after rename. Only clean up our new document.
                    owned = finalUri
                    finalUri
                },
                readPublished = { resolver.openInputStream(it) },
                checkCancelled = checkCancelled, progress = progress)
            verified = true
            return runCatching { documentName(done) }.getOrNull() ?: requestedName
        } finally {
            if (!verified) runCatching { DocumentsContract.deleteDocument(resolver, owned) }
        }
    }

    fun restore(uri: Uri, checkCancelled: () -> Unit, progress: (Long, Long?) -> Unit): StudioModels.Model =
        StudioOwnedFixtureFactory.legacyWrite(context, store.models) { restoreVacant(uri, checkCancelled, progress) }

    private fun restoreVacant(uri: Uri, checkCancelled: () -> Unit, progress: (Long, Long?) -> Unit): StudioModels.Model {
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
            val destination = File(store.models, model.name)
            check(staged.renameTo(destination)) { "Could not install the verified model." }
            if (model == StudioTranslationModel.file) StudioInstalledTranslation.published(destination)
            else StudioSpeechFiles.published(destination)
            return model
        } finally {
            if (staged.exists()) staged.delete()
        }
    }

    fun cleanInterruptedRestore() {
        try {
            StudioOwnedFixtureFactory.legacyWrite(context, store.models) {
                store.models.listFiles()?.forEach { file ->
                    if (file.name.startsWith(".studio-model-restore-") && file.name.endsWith(".partial")) file.delete()
                }
            }
        } catch (_: ExclusiveTransferSlot.Held) {
            // Cold inspection cannot claim or clean up another generation's storage.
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
