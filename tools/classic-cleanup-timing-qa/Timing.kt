package com.studiosubtitle

/** Test-only exact live Japanese content-aware timing decision, not an overlap cleaner. */
internal object ClassicTimingStage {
    data class Row(val index:Int,val start:Long,val end:Long,val text:String,val position:String)
    enum class Reason { SUBSTANTIAL_CONTENT_CHANGE, MERGED_LINE_DURATION_CHANGE, DURATION_HALLUCINATION, ABNORMALLY_SLOW_CPS }
    data class Edit(val index:Int,val reason:Reason,val previousStart:Long,val newStart:Long,val fixedEnd:Long)
    data class Result(val rows:List<Row>,val edits:List<Edit>)
    private val tags=Regex("<[^>]*?>")
    private fun pythonSpace(c:Char)=c in '\u0009'..'\u000d' || c in '\u001c'..'\u0020' ||
        c=='\u0085'||c=='\u00a0'||c=='\u1680'||c in '\u2000'..'\u200a'||
        c=='\u2028'||c=='\u2029'||c=='\u202f'||c=='\u205f'||c=='\u3000'
    private fun visible(value:String):Int = value.trim(::pythonSpace).let { it.codePointCount(0,it.length) }

    fun adjust(original:List<Row>, modified:List<Row>, minimum:Double=.5, maximum:Double=7.0):Result {
        require(minimum.isFinite() && maximum.isFinite() && minimum>0 && maximum>=minimum)
        val byOriginal=original.associateBy { it.index } // Python dict: last original wins.
        val edits=mutableListOf<Edit>()
        val rows=modified.mapIndexed { outputIndex,row ->
            val old=byOriginal[row.index]
            val length=visible(row.text)
            val duration=row.end-row.start
            val reason=old?.let {
                val oldLength=visible(it.text)
                when {
                    oldLength>0 && kotlin.math.abs(length-oldLength).toDouble()/oldLength>.3 ->
                        Reason.SUBSTANTIAL_CONTENT_CHANGE
                    kotlin.math.abs((it.end-it.start)-duration)>250 && length<20 ->
                        Reason.MERGED_LINE_DURATION_CHANGE
                    duration/1000.0>12.0 -> Reason.DURATION_HALLUCINATION
                    else -> {
                        // Unlike CPS purge, this method counts internal LF.
                        val len=visible(tags.replace(row.text,""))
                        if (len>=1 && duration>0 && len/(duration/1000.0)<1.0) Reason.ABNORMALLY_SLOW_CPS else null
                    }
                }
            }
            val adjusted=if(reason==null) row else {
                val ms=(minOf(maxOf(length/7.0,minimum),maximum)*1000.0).toLong()
                val start=maxOf(0L,row.end-ms)
                edits+=Edit(row.index,reason,row.start,start,row.end)
                row.copy(start=start,position="")
            }
            adjusted.copy(index=outputIndex+1)
        }
        return Result(rows,edits)
    }
}

fun main() {
    fun dec(v:String)=String(java.util.Base64.getDecoder().decode(v),Charsets.UTF_8)
    fun enc(v:String)=java.util.Base64.getEncoder().encodeToString(v.toByteArray(Charsets.UTF_8))
    fun row(s:String):ClassicTimingStage.Row {
        val (i,a,b,t,p)=s.split(' ',limit=5)
        return ClassicTimingStage.Row(i.toInt(),a.toLong(),b.toLong(),dec(t),dec(p))
    }
    while(true) {
        val h=readLine() ?: break
        val (o,m)=h.split(' ').map(String::toInt)
        val x=ClassicTimingStage.adjust(List(o){row(readln())},List(m){row(readln())})
        println("${x.rows.size} ${x.edits.size}")
        for(r in x.rows) println("${r.index} ${r.start} ${r.end} ${enc(r.text)} ${enc(r.position)}")
        for(e in x.edits) println("${e.index} ${e.reason.name.lowercase()} ${e.previousStart} ${e.newStart} ${e.fixedEnd}")
    }
}
