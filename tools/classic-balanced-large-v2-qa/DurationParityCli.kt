package com.studiosubtitle
object DurationParityCli {
    @JvmStatic fun main(args:Array<String>) {
        fun bits(v:Double)=java.lang.Long.toHexString(java.lang.Double.doubleToRawLongBits(v)).padStart(16,'0')
        generateSequence(::readLine).forEach{line->
            val words=if(line=="-") emptyList() else line.split('\t').mapIndexed{i,row->
                val p=row.split(';')
                val hex=p[0]
                val w=String(ByteArray(hex.length/2){hex.substring(2*it,2*it+2).toInt(16).toByte()},Charsets.UTF_8)
                StudioClassicBalancedWords.Word(listOf(i),w,p[1].toInt(),p[2].toInt(),.5)
            }
            val r=StudioClassicBalancedDuration.adjust(words)
            println((listOf(bits(r.medianDurationSeconds),bits(r.maxDurationSeconds))+r.words.map{"${bits(it.startSeconds)};${bits(it.endSeconds)}"}).joinToString("\t"))
        }
    }
}
