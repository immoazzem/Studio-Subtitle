package com.studiosubtitle

/**
 * Exact bounded prefix of WhisperJAV v1.10.4 JapanesePostProcessor default.
 * Runs pass 1 (filler removal) and pass 2 (six hierarchical splitting levels).
 * Does not implement isolated-particle merges, structural anchors, merging,
 * final formatting, tiny-fragment merging, SRT sanitation or subtitle export.
 * Raw Japanese words remain separately available; every deliberate removal is
 * traceable to its raw cue/word position. No silent omission or fallback.
 */
internal object StudioClassicFasterJapaneseDialogue {
    data class RemovedWord(val cueIndex:Int,val wordIndex:Int,val word:StudioClassicFasterWordTiming.Word)
    data class Prefix(val stages:List<List<StudioClassicFasterRegroup.Cue>>,
                      val removed:List<RemovedWord>,val rawCoverageValid:Boolean,val sourceBoundariesValid:Boolean) {
        val raw get()=stages.first()
        /** Only the output of passes 1 and 2; not the final cleaned subtitle track. */
        val cleaned get()=stages.last()
    }
    private val fillers=setOf("あの","あのー","ええと","えっと","まあ","なんか","こう","うん","はい","ええ","そう","えっ","あっ")
    private val punctuation=listOf("。","？","！","…","．",".","?","!","」","』"," ")
    private val definite=listOf("です","ます","でした","ました","ません","ましょう","でしょう","ください","ございます")
    private val strong=listOf("よ","ぞ","ぜ","わよ","のよ","ぜよ")
    private val soft=listOf("ね","な","わ","の","かな","っけ","さ")
    private val asciiSuffix=setOf('"','\'',',','.','?','!')

    /** stable-ts remove_words_by_str(strip=True, case_sensitive=False) defaults to
     * stripping only the ASCII ending punctuation in "\"',.?!", not Japanese variants.
     */
    private fun shouldRemove(text:String)=text.trim().trimEnd{it in asciiSuffix}.lowercase(java.util.Locale.ROOT) in fillers

    private fun specialPeriod(s:String):Boolean{
        // Default regroup already enabled ignore_special_periods, inherited by the
        // two split_by_gap operations but NOT by custom_operation('splitright').
        if(!s.endsWith("."))return false
        val t=s.trim()
        if(t.isEmpty()||t[0] !in 'A'..'Z'&&t[0] !in '0'..'9')return false
        return t.codePoints().filter{it!=46&&it !in 65..90&&it !in 48..57}.count()<3
    }

    private fun split(c:StudioClassicFasterRegroup.Cue,predicate:(Int)->Boolean,checkCancelled:()->Unit):List<StudioClassicFasterRegroup.Cue>{
        if(c.words.size<2)return listOf(c)
        val out=mutableListOf<StudioClassicFasterRegroup.Cue>()
        var start=0
        for(i in 0 until c.words.lastIndex){
            checkCancelled()
            if(predicate(i)){
                out+=StudioClassicFasterRegroup.Cue(c.words.subList(start,i+1).toList())
                start=i+1
            }
        }
        out+=StudioClassicFasterRegroup.Cue(c.words.subList(start,c.words.size).toList())
        return out
    }

    fun prefix(input:StudioClassicFasterRegroup.Result,sourceSamples:Long,checkCancelled:()->Unit={}):Prefix{
        checkCancelled()
        require(sourceSamples in 0..120L*16000)
        require(input.cues.size<=1792&&input.cues.sumOf{it.words.size}<=1792)
        val raw=input.cues.map{c->
            checkCancelled()
            require(c.words.isNotEmpty()&&c.words.all{it.text.isNotEmpty()&&it.start.isFinite()&&it.end.isFinite()&&it.start<=it.end})
            StudioClassicFasterRegroup.Cue(c.words.map{it.copy(ids=it.ids.toList())})
        }
        val removed=mutableListOf<RemovedWord>()
        val sanitized=raw.mapIndexedNotNull{ci,c->
            val kept=c.words.filterIndexed{wi,w->
                checkCancelled()
                val drop=shouldRemove(w.text)
                if(drop)removed+=RemovedWord(ci,wi,w)
                !drop
            }
            if(kept.isEmpty())null else StudioClassicFasterRegroup.Cue(kept)
        }
        val stages=mutableListOf(raw,sanitized)
        fun endings(pattern:List<String>,minGap:Double?=null){
            stages+=stages.last().flatMap{c->
                checkCancelled()
                split(c,{i->
                    pattern.any{c.words[i].text.endsWith(it)} &&
                        (minGap==null||c.words[i+1].start-c.words[i].end>=minGap)
                },checkCancelled)
            }
        }
        fun gaps(minGap:Double){
            stages+=stages.last().flatMap{c->
                checkCancelled()
                split(c,{i->c.words[i+1].start-c.words[i].end>minGap&&!specialPeriod(c.words[i].text)},checkCancelled)
            }
        }
        endings(punctuation)
        endings(definite)
        endings(strong,.25)
        endings(soft,.4)
        gaps(.6)
        gaps(1.2)
        val final=stages.last().flatMap{it.words}
        val removedIndices=removed.map{it.cueIndex to it.wordIndex}.toSet()
        val retained=raw.flatMapIndexed{ci,c->c.words.filterIndexed{wi,_->(ci to wi) !in removedIndices}}
        // Full raw word identities/positions, not an approximate text or token-count check.
        val complete=input.complete && removedIndices.size==removed.size && retained==final
        val limit=sourceSamples/16000.0
        val safe=input.sourceBoundariesValid && final.all{it.start in 0.0..limit && it.end in it.start..limit} &&
            final.zipWithNext().all{(a,b)->a.end<=b.start}
        return Prefix(stages.toList(),removed.toList(),complete,safe)
    }
}
