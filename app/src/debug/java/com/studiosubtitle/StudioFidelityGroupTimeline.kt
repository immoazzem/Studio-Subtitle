package com.studiosubtitle

import java.util.Locale

/** Debug differential only: WhisperJAV 18d29a5 Fidelity group, scene and stitched clocks.
 * Raw decoder records (including words) belong to the caller and are never rewritten. */
internal object StudioFidelityGroupTimeline {
    const val exportEnabled = false
    data class Span(val startSample:Int,val endSample:Int,val offset:Double)
    data class Raw(val start:Double=0.0,val end:Double=0.0,val text:String="",val avg:Double=0.0)
    data class Gate(val enabled:Boolean=true,val threshold:Double?=-1.0,val margin:Double=0.0,
                    val dropNonverbal:Boolean=false,val shortWindow:Double=1.6)
    data class Processed(val rows:List<Raw>,val logprob:Int,val nonverbal:Int)
    data class Scene(val publishedStart:Double,val rows:List<Raw>)
    data class Cue(val startMs:Long,val endMs:Long,val text:String)
    private val high=listOf("視聴ありがとうございました","ご視聴ありがとうございました","字幕作成者","提供","スポンサー")
    private val low=listOf("Thank you","視聴","Thanks for")
    private val keywords=listOf("music","applause","laugh","laughs","laughter","sfx","fx","noise","silence","ambient","moan","moans","moaning","groan","groans","sigh","sighs","breath","breathing","喘","喘ぎ","喘ぎ声","うめき","うめき声")
    private const val ignores="!！?？。、,.・~〜～ー… 　"
    private const val simple="ahmnouぁあァアんンっッふフぅゥうウおオえエはハほホ"
    private fun strip(s:String)=s.trim { it.isWhitespace() || it=='\u0085' }
    private fun nonverbal(s:String):Boolean {
        if(s.all{ it=='♪'||it=='♫'||it in ignores }) return true
        val t=strip(s.lowercase(Locale.ROOT).trim { it in "[](){}<>" })
        if(t.isEmpty()) return false
        if(keywords.any { it in t }) return true
        val v=t.filter { it !in ignores };return v.length in 1..6 && v.all { it in simple }
    }
    /** Upstream's Python slice truncates sample indices; physical scene spans from the planner are nonnegative. */
    fun bounds(size:Int,rate:Int,vad:List<Pair<Double,Double>>):Span? {
        require(size>=0 && rate>0)
        if(vad.isEmpty()) return null
        val first=vad.first().first;val last=vad.last().second
        require(first.isFinite() && last.isFinite() && first>=0 && last>=first)
        return Span((first*rate).toInt().coerceAtMost(size),(last*rate).toInt().coerceAtMost(size),first)
    }
    fun audio(scene:FloatArray,span:Span)=scene.copyOfRange(span.startSample,span.endSample)
    data class Result<T>(val diagnostic:T?,val span:Span?,val output:Processed)
    fun <T:Any> runGroup(scene:FloatArray,rate:Int,vad:List<Pair<Double,Double>>,gate:Gate,
                         decode:(FloatArray)->T?,rows:(T)->List<Raw>):Result<T> {
        val span=bounds(scene.size,rate,vad) ?: return Result(null,null,Processed(emptyList(),0,0))
        val diagnostic=decode(audio(scene,span))
        return Result(diagnostic,span,process(diagnostic?.let(rows).orEmpty(),span.offset,gate))
    }
    fun process(raw:List<Raw>,offset:Double,gate:Gate):Processed {
        require(offset.isFinite())
        var logprob=0;var non=0;val kept=mutableListOf<Raw>()
        for(s in raw) {
            require(s.start.isFinite() && s.end.isFinite() && s.avg.isFinite())
            val text=strip(s.text)
            if(text.isEmpty() || high.any { it in text }) continue
            var p=s.avg;for(w in low) if(w in text) p-=0.15
            if(gate.enabled) {
                val window=maxOf(0.4,if(gate.shortWindow==0.0)1.6 else gate.shortWindow)
                val d=maxOf(0.0,s.end-s.start);val margin=maxOf(0.0,gate.margin)
                val threshold=gate.threshold?.let { if(margin>0.0 && d<=window) it-margin else it }
                if(threshold!=null && p<threshold) { logprob++;continue }
                if(gate.dropNonverbal && nonverbal(text)) { non++; continue }
            }
            kept+=Raw(s.start+offset,s.end+offset,text,p)
        }
        return Processed(kept,logprob,non)
    }
    /** CPython timedelta(seconds=float) rounds fractional microseconds with ties to even. */
    private fun micros(v:Double):Long {
        require(v.isFinite() && kotlin.math.abs(v)<1e9)
        val sec=v.toLong();return sec*1000000L+Math.rint((v-sec)*1000000.0).toLong()
    }
    private data class Timed(val a:Long,val b:Long,val t:String)
    private val order=compareBy<Timed> { it.a }.thenBy { it.b }
    private val blankLines=Regex("\n{2,}")
    fun stitch(scenes:List<Scene>):List<Cue> {
        val all=mutableListOf<Timed>()
        for(scene in scenes.sortedBy{it.publishedStart}) {
            require(scene.publishedStart>=0)
            val off=micros(scene.publishedStart)
            val sceneRows=scene.rows.map { Timed(micros(it.start),micros(it.end),it.text) }.sortedWith(order)
            for(r in sceneRows) {
                if(r.a<0 || r.a>=r.b || strip(r.t).isEmpty()) continue  // srt.compose skips before serializing
                // Local SRT printing truncates to millis; Python text-mode read normalizes CR/LF.
                require('\r' !in r.t && "-->" !in r.t) { "Ambiguous SRT control text: no Fidelity timeline candidate." }
                val t=blankLines.replace(r.t.trim('\n'),"\n")
                val from=(r.a/1000)*1000+off;val to=(r.b/1000)*1000+off
                all+=Timed(from,if(to<=from)from+100000 else to,t)
            }
        }
        return all.sortedWith(order).map { Cue(it.a/1000,it.b/1000,blankLines.replace(it.t.trim('\n'),"\n")) }
    }
}
