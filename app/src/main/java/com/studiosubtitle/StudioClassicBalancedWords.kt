package com.studiosubtitle

import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest

/** Pinned Japanese Faster-Whisper Unicode grouping and measured DTW boundaries.
 * These words are not final subtitle cues: punctuation merge, seek and cue policy are separate.
 */
internal object StudioClassicBalancedWords {
    data class Word(val ids: List<Int>, val text: String, val startMs: Int, val endMs: Int, val confidence: Double)
    data class Result(val raw: StudioClassicBalancedAlignment.Result, val words: List<Word>)
    data class CommittedResult(val raw: StudioClassicCommittedAlignment.Result, val words: List<Word>)
    private const val eot = 50257
    private const val replacement = 0xFFFD

    // Rust tokenizer's UTF8 lossiness consumes only a valid prefix on malformed input.
    // Java String(bytes, UTF_8) differs for e.g. ED A0 80. Offsets are Unicode code points.
    internal fun lossy(bytes: ByteArray): IntArray {
        val out = ArrayList<Int>()
        var i = 0
        while (i < bytes.size) {
            val a = bytes[i].toInt() and 255
            if (a < 128) { out += a; i++; continue }
            val n = when(a) { in 0xC2..0xDF -> 2; in 0xE0..0xEF -> 3; in 0xF0..0xF4 -> 4; else -> 0 }
            if (n == 0) { out += replacement; i++; continue }
            var cp = a and (0x7F shr n)
            var j = 1
            while (j < n && i+j < bytes.size) {
                val b = bytes[i+j].toInt() and 255
                val low = if(j==1&&a==0xE0) 0xA0 else if(j==1&&a==0xF0) 0x90 else 0x80
                val high = if(j==1&&a==0xED) 0x9F else if(j==1&&a==0xF4) 0x8F else 0xBF
                if(b !in low..high) break
                cp = (cp shl 6) or (b and 63)
                j++
            }
            out += if(j==n) cp else replacement
            i+=j
        }
        return out.toIntArray()
    }

    // Independently verify the exact bytes read, without a second 3GB weight hash.
    // The caller's prior native entry verifies the entire immutable model manifest.
    internal fun loadVocabulary(file: File, checkCancelled: () -> Unit = {}): (Int) -> ByteArray {
        checkCancelled()
        val asset=StudioClassicBalancedModel.assets.single { it.name=="vocabulary.txt" }
        val path=file.toPath()
        require(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)&&Files.size(path)==asset.bytes) {"Invalid Balanced vocabulary."}
        val bytes=ByteArray(asset.bytes.toInt())
        Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS).use { input ->
            var offset=0
            while(offset<bytes.size) {
                checkCancelled()
                val n=input.read(bytes,offset,bytes.size-offset)
                require(n>0) {"Incomplete Balanced vocabulary."}
                offset+=n
            }
            require(input.read()==-1) {"Oversized Balanced vocabulary."}
        }
        require(MessageDigest.getInstance("SHA-256").digest(bytes)
            .joinToString("") {"%02x".format(it.toInt() and 255)}==asset.sha256) {"Invalid Balanced vocabulary integrity."}
        val lines=Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().split('\n')
        require(lines.size==51866 && lines.last().isEmpty()) {"Invalid Balanced vocabulary format."}
        val reversed=IntArray(324){-1}
        var next=256
        for(b in 0..255) reversed[if(b in 33..126||b in 161..172||b>=174)b else next++]=b
        return { id ->
            checkCancelled()
            require(id in 0 until eot) {"Invalid Balanced text token."}
            val encoded=lines[id]
            ByteArray(encoded.length) { j ->
                val ch=encoded[j].code
                require(ch in reversed.indices&&reversed[ch]>=0) {"Invalid Balanced ByteLevel vocabulary."}
                reversed[ch].toByte()
            }
        }
    }

    /** Map only complete genuine text token coverage; EOT is a timing boundary, never emitted.
     * If the desktop Unicode grouping would omit trailing invalid tokens, reject rather than lose text.
     */
    internal fun map(result: StudioClassicBalancedAlignment.Result, checkCancelled: () -> Unit = {},
                     token: (Int) -> ByteArray): List<Word> {
        checkCancelled()
        if(result.path.isEmpty()) return emptyList()
        val ids = result.generation.ids.filter { it < eot }
        require(!result.generation.capped&&!result.generation.noSpeech)
        return mapSelected(ids,result.probabilities,result.path,checkCancelled,token)
    }

    // Separate CTA2 route: preserve full raw generation and pending text, group only
    // committed measured IDs. Never disguise a prefix as a truncated CTL1.
    internal fun mapCommitted(result: StudioClassicCommittedAlignment.Result, checkCancelled: () -> Unit = {},
                              token: (Int) -> ByteArray): List<Word> {
        val selected=committedIds(result,checkCancelled)
        return if(selected.isEmpty())emptyList() else mapSelected(selected,result.probabilities,result.path,checkCancelled,token)
    }

    internal fun committedIds(result: StudioClassicCommittedAlignment.Result, checkCancelled: () -> Unit): List<Int> {
        checkCancelled()
        val gen=result.generation;val frames=result.frames
        require(frames in 0..3000&&gen.ids.size<=448&&gen.ids.all{it in 0..51864}&&
            gen.score.isFinite()&&gen.noSpeechProbability.isFinite()&&gen.noSpeechProbability in 0f..1f&&
            !gen.noSpeech&&gen.capped==(gen.ids.size+4>=448))
        if(gen.capped||frames<2){
            require(result.plan==null&&result.path.isEmpty()&&result.probabilities.isEmpty())
            return emptyList()
        }
        val plan=StudioClassicCommittedAlignment.plan(gen.ids,frames)
        require(result.plan==plan){"Invalid Balanced committed word plan."}
        val ids=plan.text;val n=ids.size;val cols=frames/2
        if(ids.isEmpty()){
            require(result.path.isEmpty()&&result.probabilities.isEmpty())
            return emptyList()
        }
        require(result.probabilities.size==n&&result.probabilities.all{it.isFinite()&&it in 0f..1f}&&
            result.path.size in 1..n+cols)
        var last=0 to 0
        result.path.forEachIndexed { i,(r,c)->
            checkCancelled()
            require(r in 0..n&&c in 0 until cols&&
                if(i==0)r==0&&c==0 else r-last.first in 0..1&&c-last.second in 0..1&&(r!=last.first||c!=last.second))
            last=r to c
        }
        require(last==(n to cols-1)){"Incomplete Balanced committed path."}
        return ids
    }

    /** Shared pinned Faster-Whisper Unicode word mapper for explicitly selected, contiguous
     * CT2-aligned text. Batched Faster uses its own *rounded* frame extent, not Balanced seek.
     * The caller retains raw and deferred text separately; this method never chooses a preset. */
    internal fun mapAlignedText(ids: List<Int>, probabilities: List<Float>, path: List<Pair<Int,Int>>,
                                frames: Int, checkCancelled: () -> Unit = {}, token: (Int) -> ByteArray): List<Word> {
        checkCancelled()
        require(frames in 2..3000 && ids.size <= 443 &&
            ids.all { it in 0 until eot } && probabilities.size == ids.size &&
            probabilities.all { it.isFinite() && it in 0f..1f })
        val cols=frames/2
        if(ids.isEmpty()&&path.isEmpty())return emptyList()
        require(path.size in 1..ids.size+cols)
        var last=0 to 0
        path.forEachIndexed { i,(r,c)->
            checkCancelled()
            require(r in 0..ids.size && c in 0 until cols &&
                if(i==0)r==0&&c==0 else r-last.first in 0..1&&c-last.second in 0..1&&(r!=last.first||c!=last.second))
            last=r to c
        }
        require(last==(ids.size to cols-1)) { "Incomplete Faster alignment path." }
        return if(ids.isEmpty())emptyList() else mapSelected(ids,probabilities,path,checkCancelled,token)
    }

    private fun mapSelected(ids: List<Int>, probabilities: List<Float>, path: List<Pair<Int,Int>>,
                            checkCancelled: () -> Unit, token: (Int) -> ByteArray): List<Word> {
        require(ids.isNotEmpty()&&ids.size<=443&&ids.all{it in 0 until eot}&&
            probabilities.size==ids.size&&probabilities.all{it.isFinite()&&it in 0f..1f})
        val jumps=IntArray(ids.size+1){-1}
        var row=-1;var col=-1
        for((r,c) in path) {
            checkCancelled()
            require(r in 0..ids.size && c in 0..1499 &&
                if(row<0) r==0&&c==0 else r-row in 0..1&&c-col in 0..1&&(r!=row||c!=col))
            if(r!=row) jumps[r]=c*20
            row=r;col=c
        }
        require(jumps.all{it>=0})
        val tokenBytes=ids.map{checkCancelled();token(it)}
        val all=ByteArrayOutputStream()
        tokenBytes.forEach{all.write(it)}
        val full=lossy(all.toByteArray())
        val words=mutableListOf<Word>()
        val pending=ByteArrayOutputStream()
        var start=0;var offset=0
        for(i in ids.indices) {
            checkCancelled()
            pending.write(tokenBytes[i])
            val decoded=lossy(pending.toByteArray())
            val replacementAt=decoded.indexOf(replacement)
            if(replacementAt<0||(offset+replacementAt<full.size&&full[offset+replacementAt]==replacement)) {
                val end=i+1
                val group=probabilities.subList(start,end)
                val text=String(decoded,0,decoded.size)
                words+=Word(ids.subList(start,end).toList(),text,jumps[start],jumps[end],group.map{it.toDouble()}.average())
                pending.reset();start=end;offset+=decoded.size
            }
        }
        require(start==ids.size && offset==full.size &&
            words.joinToString(""){it.text}==String(full,0,full.size)) {"Incomplete Balanced Unicode token grouping."}
        return words
    }

    fun mapCommittedVerifiedVocabulary(directory: File,result: StudioClassicCommittedAlignment.Result,
                                       checkCancelled: () -> Unit = {}): CommittedResult {
        val ids=committedIds(result,checkCancelled)
        if(ids.isEmpty())return CommittedResult(result,emptyList())
        val lookup=loadVocabulary(File(directory,"vocabulary.txt"),checkCancelled)
        return CommittedResult(result,mapSelected(ids,result.probabilities,result.path,checkCancelled,lookup))
    }

    fun mapVerifiedVocabulary(directory: File,result: StudioClassicBalancedAlignment.Result,
                              checkCancelled: () -> Unit = {}): Result {
        checkCancelled()
        if(result.path.isEmpty()) return Result(result,emptyList())
        val lookup=loadVocabulary(File(directory,"vocabulary.txt"),checkCancelled)
        return Result(result,map(result,checkCancelled,lookup))
    }
}

