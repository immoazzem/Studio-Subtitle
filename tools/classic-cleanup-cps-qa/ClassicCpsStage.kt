package com.studiosubtitle

/** Exact survivor policy of the pinned Japanese sanitizer CPS stage; not wired to an app preset. */
internal object ClassicCpsStage {
    enum class Drop { FAST, SLOW_SHORT }
    private val tags=Regex("<[^>]*?>")
    private fun pythonSpace(c:Char): Boolean = c in '\u0009'..'\u000d' || c in '\u001c'..'\u0020' ||
        c=='\u0085' || c=='\u00a0' || c=='\u1680' || c in '\u2000'..'\u200a' ||
        c=='\u2028' || c=='\u2029' || c=='\u202f' || c=='\u205f' || c=='\u3000'
    fun drop(text:String,durationMs:Long):Drop? {
        val visible=tags.replace(text,"").replace("\n","").trim(::pythonSpace)
        val n=visible.codePointCount(0,visible.length)
        if(n<1 || durationMs<=0)return null
        val cps=n/(durationMs/1000.0)
        return when {
            cps>30.0 -> Drop.FAST
            n<=4 && cps<1.0 -> Drop.SLOW_SHORT
            else -> null
        }
    }
}
fun main() {
    generateSequence(::readLine).forEach { row ->
        val (ms,payload)=row.split(' ',limit=2)
        val value=String(java.util.Base64.getDecoder().decode(payload),Charsets.UTF_8)
        println(ClassicCpsStage.drop(value,ms.toLong())?.name?:"KEEP")
    }
}
