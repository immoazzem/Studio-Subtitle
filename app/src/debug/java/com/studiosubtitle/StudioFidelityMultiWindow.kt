package com.studiosubtitle

/** Debug-only state for one continuous clip. Mirrors transcribe.py at 5f86d1d.
 * An unadvancing cursor is a failed diagnostic, never "fixed" by a guessed time.
 * This does not expose a production decoder, mutate audio, or publish subtitles. */
internal class StudioFidelityMultiWindow(val contentFrames:Int,val previousText:Boolean=false,val noSpeechThreshold:Double=.72,val logprobThreshold:Double = -1.0) {
    data class Output(val id:Int,val seek:Int,val text:String,val tokens:List<Int>,val start:Double,val end:Double,val words:List<StudioFidelityWordPost.Word>)
    init {require(contentFrames in 1..12000 && noSpeechThreshold in 0.0..1.0 && logprobThreshold.isFinite())}
    val segments=mutableListOf<Output>()
    var seek=0; private set
    var resetSince=0; private set
    var lastSpeech=0.0; private set
    val history=mutableListOf<Int>()
    val prompt get()=history.drop(resetSince)
    val frames get()=minOf(3000,maxOf(0,contentFrames-seek))
    fun skip(noSpeech:Double,avg:Double):Boolean {
        require(frames>0 && noSpeech in 0.0..1.0 && avg.isFinite())
        val shouldSkip=noSpeech>noSpeechThreshold && avg<=logprobThreshold
        if(shouldSkip) seek+=frames
        return shouldSkip
    }
    fun commit(plan:StudioFidelityWordPost.Window,words:StudioFidelityWordPost.Result,temperature:Double,decode:(List<Int>)->String) {
        require(frames>0 && plan.seek==seek && plan.frames==frames && temperature.isFinite() && temperature>=0)
        check(words.nextSeek>seek){"Pinned word-end cursor did not advance; no timeline result."}
        require(words.segments.map{it.source}==plan.spans)
        val added=words.segments.mapIndexed{i,span->
            val tokens=span.source.tokens
            val text=decode(tokens.filter{it<StudioFidelityWordPost.EOT})
            // Python str.strip also recognizes NEL and Unicode space separators.
            val clear=span.start==span.end || text.all{Character.isWhitespace(it)||Character.isSpaceChar(it)||it=='\u0085'}
            Output(segments.size+i,seek,if(clear)"" else text,if(clear)emptyList() else tokens,
                span.start,span.end,if(clear)emptyList() else span.words)
        }
        segments.addAll(added);added.forEach{history.addAll(it.tokens)}
        // The original observes last speech *before* clearing zero-time/blank segments.
        lastSpeech=words.lastSpeech;seek=words.nextSeek
        if(!previousText || temperature>.5)resetSince=history.size
    }
}
