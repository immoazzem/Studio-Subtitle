package com.studiosubtitle

import java.io.File
import java.util.Base64

/** QA-only composed existing strict cleanup differential test, does not alter app source. */
internal object StrictSrtCleanupCli {
    @JvmStatic fun main(args:Array<String>){
        require(args.size==2)
        fun dec(t:String)=String(Base64.getDecoder().decode(t),Charsets.UTF_8)
        val exact=mutableListOf<String>();val rules=mutableListOf<ClassicHallucinationRule>()
        File(args[0]).useLines{lines->lines.forEach{line->
            val p=line.split('\t')
            if(p[0]=="E"){require(p.size==2);exact+=dec(p[1])}
            else{require(p[0]=="P"&&p.size==5);rules+=ClassicHallucinationRule(dec(p[1]),dec(p[2]),p[3].toDouble(),dec(p[4]))}
        }}
        check(exact.size==3590&&rules.size==36)
        val hallucination=ClassicHallucination(exact,rules)
        fun rows(s:String)=if(s.isEmpty())emptyList()else s.split(';').map { row->
            val p=row.split(',');require(p.size==5)
            ClassicTimingStage.Row(p[0].toInt(),p[1].toLong(),p[2].toLong(),dec(p[3]),dec(p[4]))
        }
        var count=0;var mismatches=0
        File(args[1]).useLines{lines->lines.filter{it.isNotEmpty()&&!it.startsWith("#")}.forEach { line->
            val p=line.split('\t');require(p.size==3)
            val source=rows(p[1]);val expected=rows(p[2]);val original=source.toList()
            val got=ClassicCleanupStages.clean(source,hallucination::clean,{ClassicCuratedRepetition.clean(it).text})
            check(source==original){"Raw rows modified by cleanup"}
            count++
            if(got!=expected){
                mismatches++
                println("CASE ${p[0]} MISMATCH")
                println("  Source: $source")
                println("  Actual pinned: $expected")
                println("  Kotlin: $got")
            }
        }}
        println("STRICT_SRT_COMPOSED: $count synthetic fixtures, $mismatches differences, raw unchanged")
        check(mismatches==0)
    }
}
