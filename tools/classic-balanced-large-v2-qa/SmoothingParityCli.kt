package com.studiosubtitle
object SmoothingParityCli {
    @JvmStatic fun main(args:Array<String>) {
        fun bits(v:Double)=java.lang.Long.toHexString(java.lang.Double.doubleToRawLongBits(v)).padStart(16,'0')
        fun hex(w:String)=w.toByteArray(Charsets.UTF_8).joinToString(""){"%02x".format(it.toInt() and 255)}
        generateSequence(::readLine).forEach{line->
            val p=line.split('|',limit=3)
            val base=p[0].split(';')
            val seek=base[0].toLong();val last=base[1].toDouble()
            var id=0
            val words=if(p[2].isEmpty()) emptyList() else p[2].split('\t').map{row->
                val a=row.split(';');val h=a[0]
                val w=String(ByteArray(h.length/2){h.substring(2*it,2*it+2).toInt(16).toByte()},Charsets.UTF_8)
                val ids=(id until id+a[3].toInt()).toList();id+=ids.size
                StudioClassicBalancedWords.Word(ids,w,a[1].toInt(),a[2].toInt(),.5)
            }
            var start=0
            val segments=if(p[1].isEmpty()) emptyList() else p[1].split(',').map{spec->
                val v=spec.split(':');val n=v[0].toInt()
                val ids=(start until start+n).toList();start+=n
                StudioClassicSeek.Segment(v[1].toLong(),v[2].toLong(),listOf(50364)+ids+listOf(50365),StudioClassicSeek.Timing.MEASURED)
            }
            val a=StudioClassicBalancedAllocation.allocate(words,segments)
            val r=StudioClassicBalancedSmoothing.smooth(a,seek,last)
            println((listOf(bits(r.lastSpeechTimestamp))+r.segments.flatMap{s->
                listOf("S:${bits(s.startSeconds)}:${bits(s.endSeconds)}")+s.words.map{"W:${hex(it.slot.merged.text)}:${bits(it.startSeconds)}:${bits(it.endSeconds)}:${bits(it.slot.merged.confidence)}"}
            }).joinToString("\t"))
        }
    }
}
