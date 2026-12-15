package com.studiosubtitle

import java.nio.ByteBuffer
import java.security.MessageDigest

/** The English version belongs to an exact Japanese revision, not the media file name. */
data class StudioEnglishTrack(
    val sourceFingerprint: String,
    val model: String,
    val contextLines: Int,
    val cues: List<Cue>,
) {
    fun matches(source: List<Cue>): Boolean = sourceFingerprint == studioCueFingerprint(source)
}

internal fun studioTranslatableCues(cues: List<Cue>): List<Cue> =
    cues.filter { it.startMs >= 0 && it.endMs > it.startMs && it.text.isNotBlank() }.sortedBy { it.startMs }

internal fun studioCueFingerprint(cues: List<Cue>): String {
    val hash = MessageDigest.getInstance("SHA-256")
    val number = ByteBuffer.allocate(8)
    fun add(n: Long) {
        number.clear()
        number.putLong(n)
        hash.update(number.array())
    }
    val source = studioTranslatableCues(cues)
    add(source.size.toLong())
    for (cue in source) {
        add(cue.startMs)
        add(cue.endMs)
        val text = cue.text.toByteArray(Charsets.UTF_8)
        add(text.size.toLong())
        hash.update(text)
    }
    return hash.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
}
