package com.studiosubtitle

import android.content.ClipData
import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

/** Dedicated provider for generated sidecars only; no application or external path grants. */
class StudioSubtitleFileProvider : FileProvider()

private const val SHARE_CACHE = "studio-subtitle-share"
private const val SHARE_TTL_MS = 7L * 24 * 60 * 60 * 1000
private val shareFormats = mapOf("srt" to "application/x-subrip", "vtt" to "text/vtt", "ass" to "text/plain")
private val suffixes = setOf("mp4", "mkv", "mov", "m4v", "webm", "avi", "3gp", "ts", "mp3", "wav", "m4a", "aac",
    "ogg", "flac", "opus", "srt", "vtt", "ass")
private val uuidPattern = Regex("^[a-f0-9]{8}(-[a-f0-9]{4}){3}-[a-f0-9]{12}$")

internal fun subtitleShareName(title: String, extension: String): String {
    require(extension in shareFormats) { "Unsupported subtitle share format" }
    val clean = title.replace(Regex("[^\\p{L}\\p{M}\\p{N} ._'()-]+"), "_").trim(' ', '.', '_')
    val trailing = clean.substringAfterLast('.', "").lowercase()
    val stem = if (trailing in suffixes) clean.substringBeforeLast('.') else clean
    val limit = stem.offsetByCodePoints(0, minOf(56, stem.codePointCount(0, stem.length)))
    return stem.substring(0, limit).trim(' ', '.', '_').ifEmpty { "Studio Subtitle" } + "." + extension
}

private fun cleanOldShares(root: File, now: Long) {
    // Unique job directories preserve in-flight and previously granted attachments. Age only
    // this feature's own generated files; never touch a surrounding cache entry or follow links.
    root.listFiles().orEmpty().forEach { entry ->
        if (!entry.name.matches(uuidPattern) || !entry.isDirectory || entry.canonicalFile != entry.absoluteFile) return@forEach
        val modified = entry.lastModified()
        if (modified <= 0L || now - modified <= SHARE_TTL_MS) return@forEach
        entry.listFiles().orEmpty().forEach { file ->
            if (file.isFile && file.canonicalFile == file.absoluteFile && file.extension in shareFormats) file.delete()
        }
        entry.delete() // Nonempty directories (unexpected files) remain untouched.
    }
}

/** Returns an ACTION_SEND with one read-only content URI; caller opens the system chooser. */
internal suspend fun stageStudioSubtitleShare(
    context: Context, title: String, output: StudioEditorExport
): Intent = withContext(Dispatchers.IO) {
    val mime = requireNotNull(shareFormats[output.extension]) { "Unsupported subtitle share format" }
    require(output.mime == mime) { "Subtitle type conflicts with its file format" }
    require(output.body.isNotBlank()) { "No subtitles to share" }

    val root = File(context.cacheDir.canonicalFile, SHARE_CACHE)
    check(root.isDirectory || root.mkdirs()) { "Couldn't create the subtitle share cache" }
    check(root.canonicalFile == root.absoluteFile)
    runCatching { cleanOldShares(root, System.currentTimeMillis()) }

    val dir = File(root, UUID.randomUUID().toString())
    check(dir.mkdir()) { "Couldn't stage the subtitle attachment" }
    val file = File(dir, subtitleShareName(title, output.extension))
    try {
        file.writeText(output.body, Charsets.UTF_8)
        val uri = FileProvider.getUriForFile(context, context.packageName + ".subtitle-share", file)
        Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_STREAM, uri)
            clipData = ClipData.newRawUri(file.name, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    } catch (e: Exception) {
        file.delete()
        dir.delete()
        throw e
    }
}
