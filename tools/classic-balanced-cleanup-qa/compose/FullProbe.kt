package com.studiosubtitle
import java.util.Base64

fun main() {
    var hall: ClassicHallucination? = null
    fun dec(s:String)=String(Base64.getDecoder().decode(s), Charsets.UTF_8)
    fun enc(s:String)=Base64.getEncoder().encodeToString(s.toByteArray())
    fun cfg() {
        require(hall == null)
        val n = readln().toInt()
        val exact = List(n) { dec(readln()) }
        val rules = List(readln().toInt()) {
            val f = readln().split('|')
            ClassicHallucinationRule(dec(f[0]), f[1], f[2].toDouble(), dec(f[3]))
        }
        hall=ClassicHallucination(exact,rules)
    }
    fun row(s:String)=s.split(',').let { ClassicTimingStage.Row(it[0].toInt(),it[1].toLong(),it[2].toLong(),dec(it[3]),dec(it[4])) }
    fun show(r:ClassicTimingStage.Row)=listOf(r.index,r.start,r.end,enc(r.text),enc(r.position)).joinToString(",")
    fun rows(data:String)=if(data.isEmpty()) emptyList() else data.split(';').map(::row)
    generateSequence(::readLine).forEach { line ->
        val data=line.drop(2)
        when(line[0]) {
            'C' -> cfg()
            'B' -> println(ClassicCleanupStages.clean(rows(data), checkNotNull(hall)::clean,
                { com.studiosubtitle.classicqa.ClassicCuratedRepetition.clean(it).text }).joinToString(";",transform=::show))
            'L' -> println(if(ClassicCleanupStages.hasLinguisticContent(dec(data))) 1 else 0)
            'D' -> println(ClassicCleanupStages.dedup(rows(data)).joinToString(";",transform=::show))
            'F' -> println(ClassicCleanupStages.clean(rows(data), { it }, { it }).joinToString(";",transform=::show))
            else -> error("unsupported op")
        }
    }
}
