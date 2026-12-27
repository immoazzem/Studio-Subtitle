package com.studiosubtitle

/** Timed native token or segment in centiseconds from its VAD group. Negative means unavailable. */
internal data class CrispTimedText(val start: Long, val end: Long, val text: String)

/**
 * WhisperJAV 18d29a5, crispasr/lines.py::tokens_rule(cut_at_pauses=false)
 * for the ordinary Whisper-family rows. Copyright (c) 2023 meizhong986, MIT (docs/WHISPERJAV-LICENSE).
 * Marks determine text membership; only spoken units determine display times.
 */
internal class StudioCrispSpokenLines(private val groupStart: Long, private val groupEnd: Long) {
    private enum class Kind { SPOKEN, OPEN, CUT, OTHER }
    private data class Part(val text: String, val kind: Kind, var start: Long = 0, var end: Long = 0)
    private val parts = ArrayList<Part>()
    private val duration = groupEnd - groupStart

    // The duration need not itself be a multiple of 10 ms. Clamp before multiplying untrusted timestamps.
    private fun ms(cs: Long): Long = when {
        cs <= 0 -> 0
        cs > duration / 10 -> duration
        else -> cs * 10
    }

    private fun whitespace(c: Char) = c.isWhitespace() || c == '\u0085'
    private fun opening(c: Int): Boolean = when (Character.getType(c).toByte()) {
        Character.START_PUNCTUATION, Character.INITIAL_QUOTE_PUNCTUATION -> true
        else -> false
    }
    private fun mark(c: Int): Boolean = when (Character.getType(c).toByte()) {
        Character.OTHER_PUNCTUATION, Character.END_PUNCTUATION, Character.FINAL_QUOTE_PUNCTUATION ->
            c !in insideWords
        else -> opening(c)
    }
    private fun markKind(s: String): Kind = when {
        s.any { it in cutMarks } -> Kind.CUT
        s.codePoints().allMatch { Character.isWhitespace(it) || Character.isSpaceChar(it) || it == 0x85 || opening(it) } -> Kind.OPEN
        else -> Kind.OTHER
    }

    // Peel only the outside of a token. A model-timed token with a mark inside it stays indivisible.
    private fun split(s: String, start: Long, end: Long, out: MutableList<Part>) {
        if (s.codePoints().allMatch { mark(it) || Character.isWhitespace(it) || Character.isSpaceChar(it) || it == 0x85 }) {
            out += Part(s,markKind(s))
            return
        }
        var left = 0
        while (left < s.length && opening(s.codePointAt(left))) left += Character.charCount(s.codePointAt(left))
        var right = s.length
        while (right > left) {
            val cp = s.codePointBefore(right)
            if (!mark(cp) || opening(cp)) break
            right -= Character.charCount(cp)
        }
        if (left > 0) out += Part(s.substring(0,left),Kind.OPEN)
        out += Part(s.substring(left,right),Kind.SPOKEN,ms(start),ms(end))
        if (right < s.length) {
            val tail = s.substring(right)
            out += Part(tail, markKind(tail))
        }
    }

    private fun japanese(c: Int) = c in 0x3040..0x30ff || c in 0x3400..0x4dbf || c in 0x4e00..0x9fff ||
        c in 0xf900..0xfaff || c in 0xff66..0xff9f || c == 0x3005 || c == 0x3006
    private fun asciiWord(c: Int) = c in 48..57 || c in 65..90 || c in 97..122

    fun addSegment(segment: CrispTimedText, tokens: List<CrispTimedText>) {
        val text = segment.text.trim(::whitespace)
        if (text.isEmpty()) return
        fun whole() { parts += Part(text,Kind.SPOKEN,ms(segment.start),ms(segment.end)) }
        // JNI currently has no word records. Keep the original segment instead of guessing times
        // or replacing its text when tokens are missing, untimed, or cannot account for its text.
        if (tokens.isEmpty() || tokens.any { it.start < 0 || it.end < 0 }) { whole(); return }
        val local = ArrayList<Part>()
        var cursor = 0
        var pendingSpace: String? = null
        for (t in tokens) {
            val raw = t.text
            val body = raw.trim(::whitespace)
            if (body.isEmpty()) {
                if (local.isNotEmpty() && pendingSpace == null) pendingSpace = if ('　' in raw) "　" else " "
                continue
            }
            val at = text.indexOf(body,cursor)
            if (at < cursor || (cursor until at).any { !whitespace(text[it]) }) { whole(); return }
            if (pendingSpace == null && at > cursor) {
                pendingSpace = if ('　' in raw.takeWhile(::whitespace)) "　" else " "
            }
            val space = pendingSpace
            if (space != null && local.isNotEmpty()) {
                val previous = local.last().text
                val a = previous.codePointBefore(previous.length)
                val b = body.codePointAt(0)
                if (japanese(a) && japanese(b)) local += Part(space,Kind.OTHER)
                else if (asciiWord(a) || asciiWord(b)) local += Part(" ",Kind.OTHER)
            }
            pendingSpace = if (whitespace(raw.last())) " " else null
            split(body,t.start,t.end,local)
            cursor = at + body.length
        }
        if (local.isEmpty() || (cursor until text.length).any { !whitespace(text[it]) }) whole()
        else parts.addAll(local)
    }

    fun cues(): List<Cue> {
        val spoken = parts.indices.filter { parts[it].kind == Kind.SPOKEN }
        if (spoken.isEmpty()) return emptyList()
        var previous: Part? = null
        for (i in spoken) {
            val u = parts[i]
            previous?.let { p -> u.start = maxOf(u.start,p.start); p.end = minOf(p.end,u.start) }
            u.end = maxOf(u.end,u.start)
            previous = u
        }

        val ranges = ArrayList<Cue>()
        val line = StringBuilder()
        var start = parts[spoken.first()].start
        var lastEnd = 0L
        fun finish(endOfSpeech: Long) {
            var a = start
            var b = endOfSpeech
            if (b <= a) {
                b = minOf(a + 100,duration)
                if (b <= a) a = maxOf(b - 100,lastEnd,0L)
            }
            ranges += Cue(groupStart+a, groupStart+b, line.toString().trim(::whitespace))
            lastEnd = b
            line.setLength(0)
        }

        // Discard only orphan closing marks/space before the first actual opener or spoken unit.
        var begin = 0
        while (parts[begin].kind != Kind.SPOKEN && parts[begin].kind != Kind.OPEN) begin++
        for (i in begin..spoken.first()) line.append(parts[i].text)
        for (k in 1 until spoken.size) {
            val i = spoken[k-1]
            val j = spoken[k]
            val between = i+1 until j
            if (between.any { parts[it].kind == Kind.CUT }) {
                for (p in between) if (parts[p].kind != Kind.OPEN) line.append(parts[p].text)
                finish(parts[i].end)
                start = parts[j].start
                for (p in between) if (parts[p].kind == Kind.OPEN) line.append(parts[p].text)
            } else for (p in between) line.append(parts[p].text)
            line.append(parts[j].text)
        }
        for (i in spoken.last()+1 until parts.size) line.append(parts[i].text)
        finish(parts[spoken.last()].end)

        // A 100 ms repair must not overlap the next subtitle. When two sentences share the same
        // onset, serialize both as lines of one cue instead of inventing a 1 ms timestamp.
        val kept = ArrayList<Cue>()
        val pending = ArrayList<Cue>()
        for ((i, cue) in ranges.withIndex()) {
            val next = ranges.getOrNull(i+1)
            val end = if (next == null) cue.endMs else minOf(cue.endMs,maxOf(cue.startMs,next.startMs))
            if (end <= cue.startMs) pending += cue
            else {
                val a = pending.firstOrNull()?.startMs ?: cue.startMs
                val text = if (pending.isEmpty()) cue.text else pending.joinToString("\n", postfix="\n") { it.text } + cue.text
                kept += Cue(a,end,text)
                pending.clear()
            }
        }
        if (pending.isNotEmpty()) {
            val extra = pending.joinToString("\n") { it.text }
            val last = kept.lastOrNull()
            if (last != null) kept[kept.lastIndex] = last.copy(text = last.text+"\n"+extra)
            else kept += Cue((groupEnd-100).coerceAtLeast(groupStart),groupEnd,extra)
        }
        return kept
    }

    private companion object {
        const val cutMarks = "。？！…?!"
        val insideWords = "・･'\"＇＂’".codePoints().toArray().toSet()
    }
}
