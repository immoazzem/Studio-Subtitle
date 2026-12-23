package com.studiosubtitle
object AllocationParityCli {
    @JvmStatic fun main(args:Array<String>) {
        fun bits(v:Double)=java.lang.Long.toHexString(java.lang.Double.doubleToRawLongBits(v)).padStart(16,'0')
        fun hex(w:String)=w.toByteArray(Charsets.UTF_8).joinToString(""){"%02x".format(it.toInt() and 255)}
        generateSequence(::readLine).forEach{line->
            val p=line.split('|',limit=2)
            val counts=if(p[0].isEmpty()) emptyList() else p[0].split(',').map(String::toInt)
            var id=0
            val words=if(p[1].isEmpty()) emptyList() else p[1].split('\t').map{row->
                val a=row.split(';');val h=a[0]
                val w=String(ByteArray(h.length/2){h.substring(2*it,2*it+2).toInt(16).toByte()},Charsets.UTF_8)
                val ids=(id until id+a[3].toInt()).toList();id+=ids.size
                StudioClassicBalancedWords.Word(ids,w,a[1].toInt(),a[2].toInt(),.5)
            }
            var start=0
            val segments=counts.map{n->
                val ids=(start until start+n).toList();start+=n
                StudioClassicSeek.Segment(0,100,listOf(50364)+ids+listOf(50365),StudioClassicSeek.Timing.MEASURED)
            }
            val r=StudioClassicBalancedAllocation.allocate(words,segments)
            var cursor=0
            println((listOf(bits(r.medianDurationSeconds),bits(r.maxDurationSeconds))+r.slots.map{"S:${hex(it.merged.text)}:${it.merged.ids.joinToString(",")}:${bits(it.startSeconds)}:${bits(it.endSeconds)}"}+
                r.segments.map{s->val old=cursor;cursor+=s.slots.size;"A:${s.requestedStart}:${s.requestedEnd}:${s.consumedStart}:${s.consumedEnd}:$old:$cursor:${s.visibleWords.joinToString(","){hex(it.merged.text)}}"}).joinToString("\t"))
        }
    }
}
