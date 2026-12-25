package com.studiosubtitle

import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import org.json.JSONObject

/** Readable diagnostic only. Not accepted by any project subtitle/export/translation writer. */
data class StudioFidelitySummary(val status: String, val preview: String)
internal object StudioFidelityProjectHistory {
    private const val limit = 1024 * 1024
    private fun file(root: File, id: String): File {
        require(Regex("[0-9a-f]{64}").matches(id))
        return File(root, id + ".fidelity-tiny.json")
    }
    private fun summary(doc: JSONObject): StudioFidelitySummary {
        require(doc.getInt("format") == 1 && doc.getString("engine") == "fidelity-tiny-aggressive" && !doc.getBoolean("export"))
        val cues = doc.getJSONArray("cues")
        return StudioFidelitySummary(
            "Fidelity Tiny QA: ${cues.length()} diagnostic cues across ${doc.getInt("scenes")} scenes. No subtitles changed.",
            (0 until minOf(6, cues.length())).joinToString("\n") { i ->
                val c = cues.getJSONObject(i)
                "${c.getLong("startMs")}–${c.getLong("endMs")} ms  ${c.getString("text").take(160)}"
            })
    }
    fun read(root: File, id: String): StudioFidelitySummary? {
        val f = file(root,id)
        if (!Files.isRegularFile(f.toPath(), LinkOption.NOFOLLOW_LINKS)) return null
        require(f.length() in 1..limit.toLong())
        val doc = JSONObject(f.readText())
        require(doc.getString("project") == id)
        return summary(doc)
    }
    fun publish(root: File, id: String, doc: JSONObject, check: ()->Unit, commit: (()->Unit)->Unit): StudioFidelitySummary {
        check(); val dest = file(root,id)
        val info = summary(doc)
        val bytes = doc.put("project",id).toString().toByteArray(Charsets.UTF_8)
        require(bytes.size in 1..limit) { "Diagnostic too large; previous result kept." }
        check(root.isDirectory || root.mkdirs())
        require(Files.isDirectory(root.toPath(),LinkOption.NOFOLLOW_LINKS))
        val tmp = File.createTempFile("tiny-", ".partial", root)
        try {
            FileOutputStream(tmp).use { it.write(bytes); it.fd.sync() }
            check()
            commit { check(); Files.move(tmp.toPath(), dest.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING) }
            return info
        } finally { tmp.delete() }
    }
}
