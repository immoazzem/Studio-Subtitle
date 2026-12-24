package com.studiosubtitle

/**
 * Model-free port of the pinned Faster-Whisper BatchedInferencePipeline.add_word_timestamps
 * stage. Times are on the compacted speech timeline. The rounded DTW extent and the
 * fractional raw segment times are distinct from Balanced. No export or stable-ts
 * postprocessing is authorized by this result.
 */
internal object StudioClassicFasterWordTiming {
    data class RawSegment(val tokens: List<Int>, val start: Double, val end: Double)
    data class Input(val seekFrame: Long, val frames: Int, val segments: List<RawSegment>,
                      val text: List<Int>, val probabilities: List<Float>, val path: List<Pair<Int,Int>>)
    data class Word(val ids: List<Int>, val text: String, val start: Double, val end: Double, val confidence: Double)
    data class Segment(val raw: RawSegment, val words: List<Word>, val start: Double, val end: Double)
    data class Result(val segments: List<Segment>, val lastSpeechTimestamp: Double)

    fun timed(input: Input, lastSpeechTimestamp: Double, token: (Int) -> ByteArray,
              checkCancelled: () -> Unit = {}): Result {
        checkCancelled()
        require(input.seekFrame>=0 && input.frames in 100..3000 && input.frames%100==0 &&
            lastSpeechTimestamp.isFinite() && lastSpeechTimestamp>=0 &&
            input.segments.isNotEmpty() && input.segments.size<=224 && input.text.size<224)
        val expected=input.segments.map { s->
            checkCancelled()
            require(s.start.isFinite()&&s.start>=0&&s.end.isFinite()&&s.end>=s.start&&
                s.tokens.size<224&&s.tokens.all{it in 0..51864})
            s.tokens.filter { it<50257 }
        }
        require(expected.flatten()==input.text){"Incomplete Faster alignment text coverage."}
        val raw=StudioClassicBalancedWords.mapAlignedText(input.text,input.probabilities,input.path,input.frames,checkCancelled,token)
        val duration=StudioClassicBalancedDuration.adjust(raw,checkCancelled)
        val merged=StudioClassicBalancedPunctuation.merge(raw,checkCancelled=checkCancelled)
        require(raw.flatMap{it.ids}==input.text && merged.flatMap{it.ids}==input.text &&
            raw.joinToString(""){it.text}==merged.joinToString(""){it.text}) { "Incomplete Faster Unicode/punctuation grouping." }
        val offset=input.seekFrame/100.0
        val median=duration.medianDurationSeconds
        val max=duration.maxDurationSeconds
        var cursor=0
        var lastSpeech=lastSpeechTimestamp
        val results=input.segments.mapIndexed { i, segment ->
            checkCancelled()
            var saved=0
            val words=mutableListOf<Word>()
            // Upstream allocates whole merged word slots even when a single group crosses
            // a raw timestamp boundary. Preserve IDs and original slots' duration/confidence.
            while(cursor<merged.size&&saved<expected[i].size){
                checkCancelled()
                val word=merged[cursor]
                val times=duration.words[cursor]
                cursor++
                saved+=word.ids.size
                if(word.text.isNotEmpty())words+=Word(word.ids,word.text,
                    StudioClassicBalancedSmoothing.roundCentisecond(offset+times.startSeconds),
                    StudioClassicBalancedSmoothing.roundCentisecond(offset+times.endSeconds),word.confidence)
            }
            // Preserve exact raw fractional boundaries; unlike Balanced, do not quantize to seek frames.
            var start=segment.start
            var end=segment.end
            if(words.isNotEmpty()){
                if(words[0].end-lastSpeech>median*4&&
                    (words[0].end-words[0].start>max||(words.size>1&&words[1].end-words[0].start>max*2))){
                    if(words.size>1&&words[1].end-words[1].start>max){
                        val boundary=maxOf(words[1].end/2,words[1].end-max)
                        words[0]=words[0].copy(end=boundary)
                        words[1]=words[1].copy(start=boundary)
                    }
                    words[0]=words[0].copy(start=maxOf(0.0,words[0].end-max))
                }
                if(start<words[0].end&&start-.5>words[0].start)
                    words[0]=words[0].copy(start=maxOf(0.0,minOf(words[0].end-median,start)))
                else start=words[0].start
                val last=words.lastIndex
                if(end>words[last].start&&end+.5<words[last].end)
                    words[last]=words[last].copy(end=maxOf(words[last].start+median,end))
                else end=words[last].end
                lastSpeech=end
            }
            Segment(segment,words.toList(),start,end)
        }
        require(merged.drop(cursor).all{it.ids.isEmpty()&&it.text.isEmpty()}&&
            results.flatMap{it.words}.flatMap{it.ids}==input.text) { "Incomplete Faster word allocation." }
        checkCancelled()
        return Result(results,lastSpeech)
    }
}
