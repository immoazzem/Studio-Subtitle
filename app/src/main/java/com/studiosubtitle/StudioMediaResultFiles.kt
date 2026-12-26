package com.studiosubtitle

import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption

/**
 * The media worker has one writer, serialized with editor autosaves by its StudioStore.
 * Readers follow exactly one byte, never the newest-looking file. No marker means the old
 * flat layout, including untouched subtitle-only/imported projects. English remains the
 * independently fingerprinted translation and is never rewritten by transcription.
 */
internal class StudioMediaResultFiles(private val projects: File) {
    data class Tracks(val edited: File, val raw: File) {
        // AtomicFile.openRead can recover the backup of an interrupted edit on older Android.
        fun hasEdited() = edited.isFile || File(edited.path + ".bak").isFile
    }

    private fun root(id: String): File {
        require(id.isNotEmpty() && id != "." && id != ".." && '/' !in id && '\\' !in id)
        return File(File(projects, ".media-results"), id)
    }
    private fun tracks(dir: File) = Tracks(File(dir, "edited.cues"), File(dir, "raw-ja.srt"))
    private fun slot(root: File): String? {
        val marker = File(root, "current").toPath()
        if (Files.notExists(marker, LinkOption.NOFOLLOW_LINKS)) return null
        val name = Files.newInputStream(marker).use { input ->
            val b = input.read()
            if ((b != 'a'.code && b != 'b'.code) || input.read() != -1)
                throw IOException("The saved subtitle revision could not be identified.")
            b.toChar().toString()
        }
        val pair = tracks(File(root, name))
        if (!pair.hasEdited() || !pair.raw.isFile)
            throw IOException("The saved subtitle revision is incomplete. No tracks were replaced.")
        return name
    }

    fun current(id: String): Tracks {
        val root = root(id)
        val active = slot(root)
        return if (active == null) Tracks(File(projects, id + ".cues"), File(projects, id + ".raw-ja.srt"))
        else tracks(File(root, active))
    }

    /** Write and verify both tracks in the inactive slot before this one same-directory rename.
     * Interrupted staging and a leftover next-marker can be overwritten on retry; neither
     * is ever considered a result. Two slots bound private storage over repeated reruns. */
    fun publish(id: String, writeBoth: (Tracks) -> Unit, check: () -> Unit) {
        val root = root(id)
        val next = if (slot(root) == "a") "b" else "a"
        val dir = File(root, next)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Could not prepare a new subtitle revision.")
        val pair = tracks(dir)
        writeBoth(pair)
        if (!pair.edited.isFile || !pair.raw.isFile) throw IOException("Both subtitle tracks must be saved.")
        val pending = File(root, "current.next")
        FileOutputStream(pending).use { it.write(next.single().code); it.fd.sync() }
        check()
        // No copy/delete fallback: failed publication must leave the previous selector in place.
        Files.move(pending.toPath(), File(root, "current").toPath(),
            StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    }
}
