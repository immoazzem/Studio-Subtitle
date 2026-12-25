package com.studiosubtitle

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.StringReader
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction

/** Strict, bounded, all-or-nothing SubRip import. Input and cue order are not edited. */
internal object StudioSrtImport {
    const val MAX_FILE_BYTES = 4 * 1024 * 1024
    const val MAX_CUES = 20_000
    const val MAX_CUE_BYTES = 4096
    class Failure(val line: Int?, reason: String) : IllegalArgumentException(
        if (line == null) reason else "Line $line: $reason"
    )
    private val index = Regex("[0-9]+")
    private const val CLOCK = "([0-9]{1,3}):([0-5][0-9]):([0-5][0-9])[,.]([0-9]{3})"
    private val timing = Regex("""[ \t]*$CLOCK[ \t]*-->[ \t]*$CLOCK[ \t]*""")
    private val timeLike = Regex("""[ \t]*[0-9]+:[0-9]+:[0-9]+[,.][0-9]+[ \t]*-->.*""")

    /** The caller owns and closes input. Never uses ContentResolver length metadata as the bound. */
    fun parse(input: InputStream, checkCancelled: () -> Unit = {}): List<Cue> =
        parse(readSource(input, checkCancelled), checkCancelled)

    fun readSource(input: InputStream, checkCancelled: () -> Unit = {}): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(16 * 1024)
        while (true) {
            checkCancelled()
            val n = input.read(buffer, 0, minOf(buffer.size, MAX_FILE_BYTES - out.size() + 1))
            if (n < 0) break
            if (n == 0) {
                val byte = input.read()
                if (byte < 0) break
                if (out.size() == MAX_FILE_BYTES) throw Failure(null, "SRT files must be 4 MiB or smaller.")
                out.write(byte)
            } else {
                if (n > MAX_FILE_BYTES - out.size()) throw Failure(null, "SRT files must be 4 MiB or smaller.")
                out.write(buffer, 0, n)
            }
        }
        return out.toByteArray()
    }

    fun parse(bytes: ByteArray, checkCancelled: () -> Unit = {}): List<Cue> = decode(bytes, false, checkCancelled)

    fun parseProject(bytes: ByteArray, checkCancelled: () -> Unit = {}): List<Cue> =
        decode(bytes, true, checkCancelled)

    private fun decode(bytes: ByteArray, keepIds: Boolean, checkCancelled: () -> Unit): List<Cue> {
        checkCancelled()
        if (bytes.size > MAX_FILE_BYTES) throw Failure(null, "SRT files must be 4 MiB or smaller.")
        fun has(vararg prefix: Int) = bytes.size >= prefix.size &&
            prefix.indices.all { (bytes[it].toInt() and 255) == prefix[it] }
        if (has(0xff, 0xfe, 0, 0) || has(0, 0, 0xfe, 0xff))
            throw Failure(null, "UTF-32 is not supported. Save the SRT as UTF-8 and try again.")
        val (encoding, offset) = when {
            has(0xef, 0xbb, 0xbf) -> Charsets.UTF_8 to 3
            has(0xff, 0xfe) -> Charsets.UTF_16LE to 2
            has(0xfe, 0xff) -> Charsets.UTF_16BE to 2
            else -> Charsets.UTF_8 to 0
        }
        val decoded = try {
            encoding.newDecoder().onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset)).toString()
        } catch (_: CharacterCodingException) {
            throw Failure(null, "Invalid subtitle encoding. Save the SRT as UTF-8 or UTF-16 with a BOM.")
        }

        val result = mutableListOf<Cue>()
        val reader = StringReader(decoded).buffered()
        var lineNum = 0
        var textBytes = 0
        fun next(): String? {
            checkCancelled()
            val row = reader.readLine() ?: return null
            lineNum++
            if (row.any { it == '\uFEFF' || (it.isISOControl() && it != '\t') })
                throw Failure(lineNum, "Unexpected control character. Check the SRT's text encoding.")
            return row
        }
        while (true) {
            var header = next() ?: break
            if (header.isBlank()) continue
            if (result.size == MAX_CUES) throw Failure(lineNum, "SRT files can contain up to 20,000 cues.")
            if (result.isEmpty() && (header.trim().startsWith("WEBVTT") || header.trim() == "[Script Info]"))
                throw Failure(lineNum, "Only SubRip (.srt) files are supported, not WebVTT or ASS.")
            val id = header.trim().takeIf(index::matches)
            if (id != null) header = next()
                ?: throw Failure(lineNum, "Missing timestamp after the cue number.")
            val match = timing.matchEntire(header)
                ?: throw Failure(lineNum, "Expected an SRT time range such as 00:00:01,000 --> 00:00:03,000.")
            fun ms(i: Int): Long {
                val g = match.groupValues
                return (((g[i].toLong() * 60 + g[i+1].toLong()) * 60 + g[i+2].toLong()) * 1000) + g[i+3].toLong()
            }
            val start = ms(1)
            val end = ms(5)
            val timingLine = lineNum
            if (end <= start) throw Failure(timingLine, "Cue end time must be after its start time.")
            val body = StringBuilder()
            var cueBytes = 0
            while (true) {
                val row = next() ?: break
                if (row.isBlank()) break
                if (timeLike.matches(row))
                    throw Failure(lineNum, "Add a blank line before the next cue's timestamp.")
                // UTF-8 byte count preserves Japanese/CJK and supplementary characters.
                if (row.length > MAX_CUE_BYTES)
                    throw Failure(lineNum, "Cue text exceeds 4,096 UTF-8 bytes.")
                cueBytes += row.toByteArray(Charsets.UTF_8).size + if (body.isEmpty()) 0 else 1
                if (cueBytes > MAX_CUE_BYTES)
                    throw Failure(lineNum, "Cue text exceeds 4,096 UTF-8 bytes.")
                if (body.isNotEmpty()) body.append('\n')
                body.append(row)
            }
            if (body.isEmpty()) throw Failure(timingLine, "This cue has no subtitle text.")
            textBytes += cueBytes
            if (textBytes > MAX_FILE_BYTES)
                throw Failure(timingLine, "Decoded subtitle text exceeds 4 MiB.")
            result += Cue(start, end, body.toString(), if (keepIds) id else null)
        }
        if (result.isEmpty()) throw Failure(null, "This SRT contains no subtitle cues.")
        checkCancelled()
        if (!keepIds || result.none { it.sourceId == null }) return result
        // Unnumbered cues receive stable imported IDs once, avoiding all explicit source labels.
        val used = result.mapNotNull { it.sourceId?.trimStart('0') }.toHashSet()
        var candidate = 1
        return result.map { cue ->
            if (cue.sourceId != null) cue else {
                while (candidate.toString() in used) candidate++
                cue.copy(sourceId = (candidate++).toString())
            }
        }
    }
}
