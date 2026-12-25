package com.studiosubtitle

/** Debug-only one-window diagnostic, not a user-facing export path. */
internal object StudioFidelityWordPost {
    const val TS=50364
    const val EOT=50257
    data class Span(val tokens:List<Int>,val start:Double,val end:Double)
    data class Window(val seek:Int,val frames:Int,val spans:List<Span>,val pending:List<Int>,val single:Boolean,val cursor:Int){
        val text:List<Int> get()=spans.flatMap{s->s.tokens.filter{it<EOT}}
    }
    data class Word(val text:String,val start:Double,val end:Double,val prob:Double)
    data class Segment(val source:Span,val start:Double,val end:Double,val words:List<Word>)
    data class Result(val segments:List<Segment>,val nextSeek:Int,val lastSpeech:Double)
    // Pinned OpenAI MIT whisper/transcribe.py and timing.py 5f86d1d86363843179951550570367b37c5d6f78.
    // These decoded-window records retain the upstream raw segment boundaries, even where punctuation
    // spills between spans. Never expose them as saleable subtitle tracks or scheduling decisions.
    fun commit(ids:List<Int>,seek:Int,frames:Int):Window {
        require(frames in 1..3000 && seek in 0..Int.MAX_VALUE-3001 && ids.size<=448)
        require(ids.all{it in 0 until EOT || it in TS..TS+1500})
        val offset=seek*160.0/16000.0
        val single=ids.size>=2 && ids[ids.lastIndex-1]<TS && ids.last()>=TS
        val cuts=(1 until ids.size).filter{ids[it-1]>=TS&&ids[it]>=TS}
        val spans=mutableListOf<Span>()
        var cursor=seek+frames
        var cut=0
        if(cuts.isNotEmpty()){
            for(stop in cuts+if(single)listOf(ids.size) else emptyList()){
                val part=ids.subList(cut,stop).toList()
                require(part.first()>=TS && part.last()>=TS){"Malformed timestamp slice."}
                spans+=Span(part,offset+(part.first()-TS)*.02,offset+(part.last()-TS)*.02)
                cut=stop
            }
            if(!single)cursor=seek+(ids[cut-1]-TS)*2
        }else{
            val last=ids.lastOrNull{it>=TS}
            val duration=if(last==null||last==TS)frames*160.0/16000.0 else (last-TS)*.02
            spans+=Span(ids.toList(),offset,offset+duration)
            cut=ids.size
        }
        return Window(seek,frames,spans,ids.drop(cut),single,cursor)
    }

    private data class Timed(val text:String,val ids:List<Int>,val s:Double,val e:Double,val prob:Double)
    private const val PREPENDED="\"'“¿([{-"
    private const val APPENDED="\"'.。,，!！?？:：”)]}、"
    // str.strip() (including U+0085) followed by substring membership, not a single-character set.
    private fun stripSpace(c:Char)=Character.isWhitespace(c)||Character.isSpaceChar(c)||c=='\u0085'
    private fun merged(raw:MutableList<Timed>){
        var j=raw.lastIndex
        for(i in raw.size-2 downTo 0){
            val a=raw[i];val b=raw[j]
            if(a.text.startsWith(' ') && a.text.trim(::stripSpace) in PREPENDED){
                raw[j]=b.copy(text=a.text+b.text,ids=a.ids+b.ids)
                raw[i]=a.copy(text="",ids=emptyList())
            }else j=i
        }
        var i=0
        for(k in 1 until raw.size){
            val a=raw[i];val b=raw[k]
            if(!a.text.endsWith(' ') && b.text in APPENDED){
                raw[i]=a.copy(text=a.text+b.text,ids=a.ids+b.ids)
                raw[k]=b.copy(text="",ids=emptyList())
            }else i=k
        }
    }

    // find_alignment uses np.float64 times (and round(np.float64, 2)); NOT a decimal string
    // conversion or a final rounding of the segment-boundary correction values.
    private fun roundCs(time:Double)=Math.rint(time*100.0)/100.0
    fun attach(plan:Window,raw:List<StudioFidelityTinyAlignment.Word>,lastSpeech:Double):Result {
        require(lastSpeech.isFinite() && lastSpeech>=0 && raw.size<=448)
        val tokens=plan.text
        require(raw.flatMap{it.ids}==tokens){"Raw timing must belong to exactly the committed token prefix."}
        val rw=raw.map{w->
            require(w.ids.isNotEmpty()&&w.startTick in 0..1500&&w.endTick in w.startTick..1500&&w.probability in 0.0..1.0)
            Timed(w.text,w.ids,w.startTick/50.0,w.endTick/50.0,w.probability)
        }.toMutableList()
        val ds=rw.map{it.e-it.s}.filter{it!=0.0}.sorted()
        val med=minOf(.7,when{
            ds.isEmpty()->0.0
            ds.size%2==1->ds[ds.size/2]
            else->(ds[ds.size/2-1]+ds[ds.size/2])/2
        })
        val cap=med*2.0
        if(ds.isNotEmpty())for(i in 1 until rw.size){
            val w=rw[i]
            if(w.e-w.s>cap){
                if(w.text in ".。!！?？")rw[i]=w.copy(e=w.s+cap)
                else if(rw[i-1].text in ".。!！?？")rw[i]=w.copy(s=w.e-cap)
            }
        }
        merged(rw)
        val offset=plan.seek*160.0/16000.0
        var prior=lastSpeech;var k=0
        val out=plan.spans.map{s->
            var start=s.start;var end=s.end
            val count=s.tokens.count{it<EOT};var consumed=0
            val words=mutableListOf<Word>()
            // Per-segment source accounting resets consumed to zero, even if a whole merged group
            // overshot the preceding partition. Do not split/reorder a word to "fix" that behavior.
            while(k<rw.size && consumed<count){
                val w=rw[k++]
                if(w.text.isNotEmpty())words+=Word(w.text,roundCs(offset+w.s),roundCs(offset+w.e),w.prob)
                consumed+=w.ids.size
            }
            if(words.isNotEmpty()){
                if(words[0].end-prior>med*4 && (words[0].end-words[0].start>cap ||
                           words.size>1 && words[1].end-words[0].start>cap*2)){
                    if(words.size>1 && words[1].end-words[1].start>cap){
                        val boundary=maxOf(words[1].end/2,words[1].end-cap)
                        words[0]=words[0].copy(end=boundary);words[1]=words[1].copy(start=boundary)
                    }
                    words[0]=words[0].copy(start=maxOf(0.0,words[0].end-cap))
                }
                val first=words.first()
                if(start<first.end && start-.5>first.start){
                    words[0]=first.copy(start=maxOf(0.0,minOf(first.end-med,start)))
                }else start=first.start
                val last=words.last()
                if(end>last.start && end+.5<last.end){
                    words[words.lastIndex]=last.copy(end=maxOf(last.start+med,end))
                }else end=last.end
                prior=end
            }
            Segment(s,start,end,words.toList())
        }
        val wordEnd=out.asReversed().firstNotNullOfOrNull{it.words.lastOrNull()?.end}?:out.lastOrNull()?.end
        val next=if(!plan.single && wordEnd!=null && wordEnd>offset)Math.rint(wordEnd*100.0).toInt() else plan.cursor
        return Result(out,next,wordEnd?:lastSpeech)
    }
}
