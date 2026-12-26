package com.studiosubtitle

import android.util.JsonReader
import android.util.JsonToken
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStreamReader
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.NoSuchFileException
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

enum class StudioEnglishIssue(val notice: String) {
    UNREADABLE("Saved English could not be read."),
    COPIES("An unfinished or conflicting English copy was found."),
    CHANGED("Saved English changed after this project was opened."),
    MISSING("The previously saved English is not available."),
    SAVE_UNVERIFIED("The English save could not be verified.")
}
internal class StudioEnglishFileProblem(val issue: StudioEnglishIssue) : IOException(issue.notice)
enum class StudioEnglishExport { SAVED, READABLE_COPY, LAST_OPENED_COPY }
data class StudioDiskEnglish(val track: StudioEnglishTrack, val revision: String)

/** Inspect without AtomicFile.openRead(): Android may rename a legacy backup OVER a readable
 * base or delete a staging copy just by opening it. Only an explicit save may change a file. */
internal object StudioEnglishSidecar {
    private const val MAX_BYTES = 16 * 1024 * 1024
    private val fingerprint = Regex("[0-9a-f]{64}")
    private fun unreadable(): Nothing = throw StudioEnglishFileProblem(StudioEnglishIssue.UNREADABLE)

    private fun size(file: File): Long? = try {
        val attrs = Files.readAttributes(file.toPath(), BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
        if (!attrs.isRegularFile || attrs.size() !in 1L..MAX_BYTES.toLong()) unreadable()
        attrs.size()
    } catch (_: NoSuchFileException) { null } // Not "any failure to open": directories/denials are not absence.

    private fun exactBytes(file: File, size: Long): ByteArray = DataInputStream(file.inputStream()).use { input ->
        ByteArray(size.toInt()).also { input.readFully(it); if (input.read() != -1) unreadable() }
    }

    @Synchronized fun read(file: File, japanese: List<Cue>? = null): StudioDiskEnglish? {
        try {
            val backup = File(file.path + ".bak")
            val baseSize = size(file)
            val backupSize = size(backup)
            if (size(File(file.path + ".new")) != null) throw StudioEnglishFileProblem(StudioEnglishIssue.COPIES)
            val bytes = when {
                baseSize == null && backupSize == null -> return null
                baseSize == null -> exactBytes(backup, requireNotNull(backupSize))
                backupSize == null -> exactBytes(file, baseSize)
                else -> {
                    if (baseSize != backupSize) throw StudioEnglishFileProblem(StudioEnglishIssue.COPIES)
                    exactBytes(file, baseSize).also {
                        if (!it.contentEquals(exactBytes(backup, backupSize))) throw StudioEnglishFileProblem(StudioEnglishIssue.COPIES)
                    }
                }
            }
            return decode(bytes, japanese)
        } catch (e: StudioEnglishFileProblem) { throw e }
        catch (_: Exception) { unreadable() } // Parser/provider details can contain subtitle text or a private path.
    }

    /** This separate opt-in export never establishes the authoritative saved track. Only
     * independently readable committed candidates qualify; never choose between different
     * valid versions and never call a possibly unfinished staging file a translation. */
    @Synchronized fun recoverable(file: File, japanese: List<Cue>): StudioDiskEnglish? {
        var only: StudioDiskEnglish? = null
        for (candidate in listOf(file, File(file.path + ".bak"))) {
            val copy = try {
                val length = size(candidate) ?: continue
                decode(exactBytes(candidate, length), japanese)
            } catch (_: Exception) { continue }
            if (only != null && only.revision != copy.revision) return null
            only = copy
        }
        return only
    }

    /** Exactly the version-1 schema written by Studio. Do not coerce a damaged field, replace
     * malformed UTF-8, or ignore a trailing document and then advertise the result as English. */
    fun decode(bytes: ByteArray, japanese: List<Cue>? = null): StudioDiskEnglish {
        require(bytes.size in 1..MAX_BYTES)
        val track = JsonReader(InputStreamReader(bytes.inputStream(), Charsets.UTF_8.newDecoder())).use { reader ->
            var version: Long? = null
            var revision: String? = null
            var model: String? = null
            var context: Long? = null
            var cues: List<Cue>? = null
            reader.fields { name ->
                when (name) {
                    "version" -> version = reader.integer()
                    "japaneseRevision" -> revision = reader.string()
                    "model" -> model = reader.string()
                    "contextLines" -> context = reader.integer()
                    "cues" -> {
                        reader.beginArray()
                        val rows = mutableListOf<Cue>()
                        while (reader.hasNext()) {
                            require(rows.size < 25_000)
                            rows.add(reader.cue())
                        }
                        reader.endArray()
                        require(rows.isNotEmpty())
                        cues = rows
                    }
                    else -> unreadable()
                }
            }
            require(reader.peek() == JsonToken.END_DOCUMENT && version == 1L && context in setOf(0L, 2L, 4L))
            val rev = requireNotNull(revision); require(fingerprint.matches(rev))
            val label = requireNotNull(model); require(label.isNotBlank())
            StudioEnglishTrack(rev, label, requireNotNull(context).toInt(), requireNotNull(cues))
        }
        if (japanese != null && track.matches(japanese)) {
            val source = studioTranslatableCues(japanese)
            require(source.size == track.cues.size && source.indices.all { i ->
                val a = source[i]; val b = track.cues[i]
                a.startMs == b.startMs && a.endMs == b.endMs && a.sourceId == b.sourceId
            })
        }
        val stamp = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it.toInt() and 255) }
        return StudioDiskEnglish(track, stamp)
    }

    private fun JsonReader.string(): String {
        require(peek() == JsonToken.STRING)
        return nextString().also { value ->
            // A strict byte decoder alone cannot see an ASCII JSON escape for an isolated
            // UTF-16 surrogate. Such a string would silently become "?" in a UTF-8 SRT.
            var i = 0
            while (i < value.length) {
                val ch = value[i++]
                if (ch.isHighSurrogate()) { require(i < value.length && value[i++].isLowSurrogate()) }
                else require(!ch.isLowSurrogate())
            }
        }
    }
    private fun JsonReader.integer(): Long { require(peek() == JsonToken.NUMBER); return nextString().toLong() }
    private inline fun JsonReader.fields(read: (String) -> Unit) {
        beginObject()
        val seen = mutableSetOf<String>()
        while (hasNext()) { val name = nextName(); require(seen.add(name)); read(name) }
        endObject()
    }
    private fun JsonReader.cue(): Cue {
        var start: Long? = null; var end: Long? = null; var text: String? = null; var id: String? = null
        fields { name ->
            when (name) {
                "start" -> start = integer()
                "end" -> end = integer()
                "text" -> text = string()
                "sourceId" -> if (peek() == JsonToken.NULL) nextNull() else id = string().also { value ->
                    require(value.isNotEmpty() && value.all { it in '0'..'9' })
                }
                else -> unreadable()
            }
        }
        val a = requireNotNull(start); val b = requireNotNull(end); val body = requireNotNull(text)
        require(a >= 0 && b > a && body.isNotBlank())
        return Cue(a, b, body, id)
    }
}
