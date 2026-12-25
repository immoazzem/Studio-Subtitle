package com.studiosubtitle

import java.io.*
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.security.DigestInputStream
import java.security.DigestOutputStream
import java.security.MessageDigest

/** SSP1 is a closed record schema, not a filesystem archive. It contains no paths, URIs,
 * database keys, media, models or executable content. The trailer detects damage, not authorship. */
internal data class PortableSubtitleProject(
    val title: String, val japanese: List<Cue>, val original: ByteArray?, val english: StudioEnglishTrack?
)

internal object StudioProjectArchive {
    const val MAX_BYTES = 16 * 1024 * 1024
    private const val MAX_FIELD = 16 * 1024
    private const val MAGIC = 0x53535041 // SSPA
    private const val VERSION = 1

    private fun invalid(): Nothing = throw IOException("Invalid or damaged Studio project backup. No project was restored.")
    private fun must(ok: Boolean) { if (!ok) invalid() }
    private fun utf8(bytes: ByteArray) = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    private fun stringBytes(value: String): ByteArray {
        must(value.length <= MAX_FIELD)
        val buffer = Charsets.UTF_8.newEncoder().encode(CharBuffer.wrap(value))
        return ByteArray(buffer.remaining()).also { buffer.get(it) }
    }
    private fun DataOutputStream.string(s: String, max: Int = MAX_FIELD) {
        val bytes = stringBytes(s); must(bytes.size <= max); writeInt(bytes.size); write(bytes)
    }
    private fun DataInputStream.blob(max: Int): ByteArray {
        val n = readInt(); must(n in 0..max); return ByteArray(n).also { readFully(it) }
    }
    private fun DataInputStream.string(max: Int = MAX_FIELD): String = utf8(blob(max))
    private fun DataInputStream.flag(): Boolean = when (readUnsignedByte()) {
        0 -> false; 1 -> true; else -> invalid()
    }
    private fun validCue(c: Cue) {
        must(c.startMs >= 0 && c.endMs > c.startMs)
        must(c.sourceId == null || (c.sourceId.length in 1..128 && c.sourceId.all { it in '0'..'9' }))
    }
    private fun DataOutputStream.rows(rows: List<Cue>, check: () -> Unit) {
        must(rows.size in 1..StudioSrtImport.MAX_CUES)
        writeInt(rows.size)
        for (c in rows) {
            check(); validCue(c); writeLong(c.startMs); writeLong(c.endMs)
            writeBoolean(c.sourceId != null); c.sourceId?.let { string(it, 128) }; string(c.text)
        }
    }
    private fun DataInputStream.rows(check: () -> Unit): List<Cue> {
        val n = readInt(); must(n in 1..StudioSrtImport.MAX_CUES)
        return List(n) {
            check(); val start = readLong(); val end = readLong(); val id = if (flag()) string(128) else null
            Cue(start, end, string(), id).also(::validCue)
        }
    }
    private fun validate(v: PortableSubtitleProject) {
        must(v.title.isNotBlank() && v.title.length <= 1024 && v.title !in setOf(".","..") && v.title.none { it < ' ' || it == '/' || it == '\\' })
        must(v.original == null || v.original.size in 1..StudioSrtImport.MAX_FILE_BYTES)
        val e=v.english ?: return
        must(e.sourceFingerprint.length == 64 && e.sourceFingerprint.all { it in '0'..'9' || it in 'a'..'f' })
        must(e.model.isNotBlank() && e.model.length <= 256 && e.contextLines in setOf(0, 2, 4))
        if (e.matches(v.japanese)) {
            val source=studioTranslatableCues(v.japanese); must(source.size==e.cues.size)
            must(source.indices.all { i -> val a=source[i]; val b=e.cues[i]
                a.startMs==b.startMs && a.endMs==b.endMs && a.sourceId==b.sourceId })
        }
    }
    /** Does not close caller's streams. No transport length or provider metadata is trusted. */
    fun write(v: PortableSubtitleProject, target: OutputStream, check: () -> Unit = {}) {
        validate(v)
        var count=0
        val limited=object : OutputStream() {
            private fun advance(n:Int) { if (n > MAX_BYTES-count) throw IOException("Project backup exceeds the 16 MiB limit."); count+=n }
            override fun write(b:Int) { advance(1); target.write(b) }
            override fun write(b:ByteArray, off:Int, len:Int) { advance(len); target.write(b,off,len) }
            override fun flush()=target.flush()
        }
        val md=MessageDigest.getInstance("SHA-256")
        val digest=DigestOutputStream(limited,md)
        val out=DataOutputStream(digest)
        out.writeInt(MAGIC); out.writeInt(VERSION); out.string(v.title,4096); out.rows(v.japanese,check)
        out.writeBoolean(v.original!=null); v.original?.let { out.writeInt(it.size); out.write(it) }
        out.writeBoolean(v.english!=null); v.english?.let {
            out.string(it.sourceFingerprint,64); out.string(it.model,1024); out.writeInt(it.contextLines); out.rows(it.cues,check)
        }
        check(); digest.on(false); out.write(md.digest()); out.flush()
    }
    fun read(source: InputStream, check: () -> Unit = {}): PortableSubtitleProject {
        var remaining=MAX_BYTES
        val buffered=source.buffered()
        val limited=object : InputStream() {
            override fun read(): Int {
                val v=buffered.read()
                if (v != -1) { if (remaining == 0) invalid(); remaining-- }
                return v
            }
            override fun read(b:ByteArray,off:Int,len:Int): Int {
                if (len==0) return 0
                if (remaining==0) { if (buffered.read()==-1) return -1; invalid() }
                val n=buffered.read(b,off,minOf(len,remaining)); if(n==0) invalid(); if(n>0) remaining-=n
                return n
            }
        }
        val md=MessageDigest.getInstance("SHA-256"); val digest=DigestInputStream(limited,md); val input=DataInputStream(digest)
        try {
            check(); must(input.readInt()==MAGIC)
            if (input.readInt()!=VERSION) throw IOException("Unsupported Studio project version. Update the app before restoring.")
            val title=input.string(4096); val cues=input.rows(check)
            val raw=if(input.flag()) input.blob(StudioSrtImport.MAX_FILE_BYTES) else null
            val en=if(input.flag()) StudioEnglishTrack(input.string(64),input.string(1024),input.readInt(),input.rows(check)) else null
            digest.on(false); val expected=md.digest(); val actual=ByteArray(32).also(input::readFully)
            must(MessageDigest.isEqual(actual,expected) && input.read()==-1); check()
            return PortableSubtitleProject(title,cues,raw,en).also(::validate)
        } catch (_: EOFException) { invalid() }
    }
}
