package com.studiosubtitle
import java.util.Base64

fun main() {
    fun dec(s:String)=String(Base64.getDecoder().decode(s), Charsets.UTF_8)
    fun enc(s:String)=Base64.getEncoder().encodeToString(s.toByteArray())
    fun row(s:String)=s.split(',').let { ClassicTimingStage.Row(it[0].toInt(),it[1].toLong(),it[2].toLong(),dec(it[3]),dec(it[4])) }
    fun show(r:ClassicTimingStage.Row)=listOf(r.index,r.start,r.end,enc(r.text),enc(r.position)).joinToString(",")
    fun rows(data:String)=if(data.isEmpty()) emptyList() else data.split(';').map(::row)
    generateSequence(::readLine).forEach { line ->
        val data=line.drop(2)
        when(line[0]) {
            'L' -> println(if(ClassicCleanupStages.hasLinguisticContent(dec(data))) 1 else 0)
            'D' -> println(ClassicCleanupStages.dedup(rows(data)).joinToString(";",transform=::show))
            'F' -> println(ClassicCleanupStages.clean(rows(data), { it }, { it }).joinToString(";",transform=::show))
            else -> error("unsupported op")
        }
    }
}
