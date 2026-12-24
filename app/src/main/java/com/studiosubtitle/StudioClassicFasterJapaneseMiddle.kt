package com.studiosubtitle

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

/**
 * Independently verified JapanesePostProcessor phases 3,4,5 only.
 * Never called by the default Faster path: phases 2.5 and 6 have a pinned
 * upstream pair-index incompatibility and must remain explicitly gated.
 * Receives a supplied cue partition (all initially unlocked, as required by
 * prior default regroup/prefix). No word text/token/time edits or export.
 */
internal object StudioClassicFasterJapaneseMiddle {
    data class LockedWord(val word:StudioClassicFasterWordTiming.Word,val left:Boolean=false,val right:Boolean=false)
    data class Result(val rawInput:List<StudioClassicFasterRegroup.Cue>,
                      val stages:List<List<List<LockedWord>>>,
                      val rawCoverageValid:Boolean,val sourceBoundariesValid:Boolean)
    private val ending=listOf("ね","よ","わ","の","ぞ","ぜ","さ","か","かな","な",
        "じゃん","っしょ","んだ","わけ","かも","だろう","わ","で","ねん","な","や",
        "かしら","こと","わね","のよ","ぜ","ぞ","だい","かい")
    private val polite=listOf("です","ます","でした","ましょう","ませんか")
    private val questions=listOf("の","か")
    private val conversation=listOf("てる","でる","ちゃう","じゃう","とく","どく","んない")
    private val expression=listOf("ああ","うう","ええ","おお","はあ","ふう","あっ","うっ","はっ","ふっ","んっ")
    private val commas=listOf("、","，",",")
    private fun text(s:List<LockedWord>)=s.joinToString(""){it.word.text}
    private fun count(s:String)=s.codePointCount(0,s.length)
    private fun chars(s:List<LockedWord>)=s.sumOf{count(it.word.text)}
    private fun norm(s:String,strip:Boolean)=s.lowercase(Locale.ROOT).let{if(strip)it.trim() else it}
    private fun duration(w:LockedWord)=BigDecimal(w.word.end-w.word.start).setScale(3,RoundingMode.HALF_EVEN).toDouble()
    private fun canMerge(parts:List<List<LockedWord>>,i:Int)=!parts[i].last().right&&!parts[i+1].first().left
    private fun specialPeriod(s:String):Boolean{
        if(!s.endsWith("."))return false
        val t=s.trim()
        if(t.isEmpty()||t[0] !in 'A'..'Z'&&t[0] !in '0'..'9')return false
        return t.codePoints().filter{it!=46&&it !in 65..90&&it !in 48..57}.count()<3
    }

    // NumPy v2.2.6 DOUBLE_pairwise_sum guard for get_duration_indices.
    // Source: numpy/_core/src/umath/loops_utils.h.src, PW_BLOCKSIZE 128.
    // Only the initial np.sum() threshold guard uses this reduction; the
    // following per-word accumulation is sequential as pinned stable-ts.
    private fun pairwise(a:DoubleArray,off:Int,n:Int):Double{
        if(n<8){var x=-0.0;for(i in 0 until n)x+=a[off+i];return x}
        if(n<=128){
            val r=DoubleArray(8){a[off+it]}
            var i=8
            while(i<n-n%8){for(j in 0..7)r[j]+=a[off+i+j];i+=8}
            var x=((r[0]+r[1])+(r[2]+r[3]))+((r[4]+r[5])+(r[6]+r[7]))
            while(i<n){x+=a[off+i];i++}
            return x
        }
        val half=n/2-(n/2)%8
        return pairwise(a,off,half)+pairwise(a,off+half,n-half)
    }
    private fun selectedLength(s:List<LockedWord>):List<Int>{
        if(s.size<2)return emptyList()
        var words=0;var chars=0
        val cuts=mutableListOf<Int>()
        for((i,w) in s.withIndex()){
            words++;chars+=count(w.word.text)
            // Pinned split_by_length(even_split=False, include_lock=False).
            if(i>0&&(words>15||chars>35)){
                cuts+=i-1;words=1;chars=count(w.word.text)
            }
        }
        return cuts
    }
    private fun selectedDuration(s:List<LockedWord>):List<Int>{
        if(s.isEmpty())return emptyList()
        val d=s.map(::duration).toDoubleArray()
        if(pairwise(d,0,d.size)<=8.5)return emptyList()
        var total=0.0;val cuts=mutableListOf<Int>()
        for(i in d.indices){
            total+=d[i]
            if(i>0&&total>8.5){cuts+=i-1;total=d[i]}
        }
        return cuts
    }
    private fun split(s:List<LockedWord>,chosen:List<Int>,lock:Boolean):List<List<LockedWord>>{
        val cuts=chosen.distinct().sorted().filter{it in 0 until s.lastIndex&&!specialPeriod(s[it].word.text)}
        if(cuts.isEmpty())return listOf(s)
        var prev=0
        val pieces=(cuts+s.lastIndex).map{i->s.subList(prev,i+1).toList().also{prev=i+1}}
        if(!lock)return pieces
        return pieces.mapIndexed{i,piece->
            piece.mapIndexed{j,w->
                w.copy(left=w.left||(i>0&&j==0),right=w.right||(i<pieces.lastIndex&&j==piece.lastIndex))
            }
        }
    }

    fun applyIndependent(input:List<StudioClassicFasterRegroup.Cue>,sourceSamples:Long,
                         priorCoverageValid:Boolean,priorBoundsValid:Boolean,checkCancelled:()->Unit={}):Result {
        checkCancelled()
        require(sourceSamples in 0..120L*16000)
        require(input.size<=1792&&input.sumOf{it.words.size}<=1792)
        val raw=input.map { cue->
            checkCancelled()
            require(cue.words.isNotEmpty()&&cue.words.all{it.text.isNotEmpty()&&it.start.isFinite()&&it.end.isFinite()&&it.end>=it.start})
            StudioClassicFasterRegroup.Cue(cue.words.map{it.copy(ids=it.ids.toList())})
        }
        val stages=mutableListOf(raw.map{c->c.words.map{LockedWord(it)}})
        fun anchors(prefixes:List<String> = emptyList(),suffixes:List<String> = emptyList(),
                    left:Boolean=false,right:Boolean=true,strip:Boolean=true){
            stages+=stages.last().map{s->s.map{w->
                checkCancelled()
                val t=norm(w.word.text,strip)
                val match=prefixes.any{t.startsWith(norm(it,strip))}||suffixes.any{t.endsWith(norm(it,strip))}
                if(match)w.copy(left=w.left||left,right=w.right||right) else w
            }}
        }
        anchors(prefixes=listOf("「","『"),left=true,right=false,strip=false)
        anchors(suffixes=listOf("」","』"),strip=false)
        anchors(suffixes=ending)
        anchors(suffixes=polite)
        anchors(suffixes=questions)
        // custom_operation doesn't strip word text or lowercase.
        stages+=stages.last().map{s->s.map{w->
            checkCancelled()
            if(conversation.any{w.word.text.endsWith(it)})w.copy(right=true)else w
        }}
        anchors(prefixes=expression,suffixes=expression,left=true,right=true)

        fun merge(indices:List<Int>,sumMax:Boolean){
            val parts=stages.last().toMutableList()
            for(i in indices.distinct().sortedDescending()){
                checkCancelled()
                val a=parts[i];val b=parts[i+1]
                val tooMany=if(sumMax)a.size+b.size>15 else a.size>15&&b.size>15
                val tooLong=if(sumMax)chars(a)+chars(b)>40 else chars(a)>40&&chars(b)>40
                if(tooMany||tooLong)continue
                parts[i]=a+b;parts.removeAt(i+1)
            }
            stages+=parts.toList()
        }
        var parts=stages.last()
        val cuts=mutableListOf<Int>()
        for(i in 0 until parts.lastIndex){
            checkCancelled()
            val t=text(parts[i])
            for(p in commas){
                if(t.endsWith(p))cuts+=i
                else if(i>0&&t.startsWith(p))cuts+=i-1
            }
        }
        merge(cuts.distinct().filter{canMerge(parts,it)},false)
        parts=stages.last()
        merge((0 until parts.lastIndex).filter{i->checkCancelled();parts[i+1].first().word.start-parts[i].last().word.end<=.3&&canMerge(parts,i)},true)

        stages+=stages.last().flatMap{s->checkCancelled();split(s,selectedLength(s),false)}
        stages+=stages.last().flatMap{s->checkCancelled();split(s,selectedDuration(s),true)}
        val words=stages.last().flatten().map{it.word}
        val complete=priorCoverageValid&&raw.flatMap{it.words}==words
        val max=sourceSamples/16000.0
        val safe=priorBoundsValid&&words.all{it.start in 0.0..max&&it.end in it.start..max}&&
            words.zipWithNext().all{(a,b)->a.end<=b.start}
        return Result(raw,stages.toList(),complete,safe)
    }
}
