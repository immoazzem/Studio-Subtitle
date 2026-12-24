package com.studiosubtitle

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ceil

/** FST1 little-endian bounded whole-input QA wire; distinct from CTL1 / CTA2.
 * Validates the complete native packet independently before any word timing.
 * Deferred IDs remain explicit raw diagnostics and never authorize export.
 */
internal object StudioClassicFasterPacket {
    const val maxBytes=262144
    const val maxSamples=120L*16000
    data class Geometry(val offsetSamples:Long,val sampleCount:Int)
    data class Row(val geometry:Geometry,val rawIds:List<Int>,val score:Float,val avgLogprob:Float,
                   val noSpeechProbability:Float,val input:StudioClassicFasterWordTiming.Input,val deferredText:List<Int>)
    data class Batch(val rows:List<Row>) {
        val allCommitted get()=rows.all{it.deferredText.isEmpty()}
    }
    internal fun validateGeometry(expected:List<Geometry>,checkCancelled:()->Unit={}){
        checkCancelled()
        require(expected.size in 1..8)
        var next=0L
        for(w in expected){
            checkCancelled()
            require(w.offsetSamples==next&&w.sampleCount in 1..480000&&w.sampleCount.toLong()<=maxSamples-next){
                "Invalid Faster compacted QA input geometry."
            }
            next+=w.sampleCount
        }
    }
    private class Reader(bytes:ByteArray,val checkCancelled:()->Unit) {
        val b=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun n32():Int {require(b.remaining()>=4);return b.int.also{require(it>=0)}}
        fun n64():Long {require(b.remaining()>=8);return b.long.also{require(it>=0)}}
        fun f32():Float {require(b.remaining()>=4);return b.float.also{require(it.isFinite())}}
        fun f64():Double {require(b.remaining()>=8);return b.double.also{require(it.isFinite())}}
        fun ids():List<Int>{
            val size=n32();require(size<224&&b.remaining()>=size*4)
            return List(size){checkCancelled();n32().also{require(it<=51864)}}
        }
    }
    private data class Plan(val seek:Long,val frames:Int,val segments:List<StudioClassicFasterWordTiming.RawSegment>,
                            val text:List<Int>,val deferred:List<Int>)
    private fun expectedPlan(raw:List<Int>,geometry:Geometry,checkCancelled:()->Unit):Plan {
        val timestamp=50364
        val offset=geometry.offsetSamples/16000.0
        val duration=geometry.sampleCount/16000.0
        val seek=(offset*100).toLong();val frames=ceil(duration).toInt()*100
        val segments=mutableListOf<StudioClassicFasterWordTiming.RawSegment>()
        fun time(id:Int)=offset+(id-timestamp)*.02
        fun slice(lo:Int,hi:Int,start:Double,end:Double){
            checkCancelled()
            require(lo in 0..hi&&hi<=raw.size&&start.isFinite()&&end.isFinite()&&end>=start)
            segments+=StudioClassicFasterWordTiming.RawSegment(raw.subList(lo,hi).toList(),start,end)
        }
        val cuts=(1 until raw.size).filter{raw[it]>=timestamp&&raw[it-1]>=timestamp}.toMutableList()
        val singleEnd=raw.size>=2&&raw[raw.lastIndex-1]<timestamp&&raw.last()>=timestamp
        var deferred=emptyList<Int>()
        if(cuts.isNotEmpty()){
            if(singleEnd)cuts+=raw.size
            var last=0
            for(cut in cuts){
                checkCancelled()
                require(cut>last&&raw[last]>=timestamp&&raw[cut-1]>=timestamp)
                slice(last,cut,time(raw[last]),time(raw[cut-1]));last=cut
            }
            deferred=raw.drop(last).filter{it<50257}
        }else{
            val last=raw.lastOrNull{it>=timestamp}
            val end=if(last!=null&&last!=timestamp)time(last)else offset+duration
            slice(0,raw.size,offset,end)
        }
        val text=segments.flatMap{s->s.tokens.filter{it<50257}}
        return Plan(seek,frames,segments,text,deferred)
    }

    fun parse(bytes:ByteArray,expected:List<Geometry>,checkCancelled:()->Unit={}):Batch {
        validateGeometry(expected,checkCancelled)
        require(bytes.size in 16..maxBytes)
        val r=Reader(bytes,checkCancelled)
        require(r.n32()==0x31545346&&r.n32()==bytes.size&&r.n32()==expected.size&&r.n32()==0){
            "Invalid Faster packet header."
        }
        val rows=expected.map { g->
            checkCancelled()
            require(r.n64()==g.offsetSamples&&r.n32()==g.sampleCount)
            val score=r.f32();val average=r.f32();val noSpeech=r.f32()
            require(noSpeech in 0f..1f&&r.n32()==0){"Unexpected cap/metadata in aligned Faster packet"}
            val raw=r.ids()
            require(average==((score.toDouble()*raw.size)/(raw.size+1.0)).toFloat()){"Faster score extent differs"}
            val plan=expectedPlan(raw,g,checkCancelled)
            val seek=r.n64();val frames=r.n32()
            require(seek==plan.seek&&frames==plan.frames)
            val nSegments=r.n32();require(nSegments==plan.segments.size)
            val segments=List(nSegments){
                val start=r.f64();val end=r.f64();val ids=r.ids()
                StudioClassicFasterWordTiming.RawSegment(ids,start,end)
            }
            val accepted=r.ids();val deferred=r.ids()
            require(segments==plan.segments&&accepted==plan.text&&deferred==plan.deferred){
                "Faster timestamp partition or deferred text changed."
            }
            val pCount=r.n32();require(pCount==accepted.size&&r.b.remaining()>=pCount*4)
            val probs=List(pCount){checkCancelled();r.f32().also{require(it in 0f..1f)}}
            val nPath=r.n32();val cols=frames/2
            require(nPath<=accepted.size+cols&&r.b.remaining()>=nPath*8)
            val path=List(nPath){checkCancelled();r.n32() to r.n32()}
            if(accepted.isNotEmpty()||path.isNotEmpty()){
                require(path.isNotEmpty()&&path.first()==(0 to 0)&&path.last()==(accepted.size to cols-1))
                var prev=path.first()
                for((i,p) in path.withIndex()){
                    checkCancelled()
                    require(p.first<=accepted.size&&p.second<cols&&
                        (i==0||(p.first>=prev.first&&p.second>=prev.second&&p.first-prev.first<=1&&p.second-prev.second<=1&&p!=prev)))
                    prev=p
                }
            }
            Row(g,raw,score,average,noSpeech,StudioClassicFasterWordTiming.Input(seek,frames,segments,accepted,probs,path),deferred)
        }
        checkCancelled();require(!r.b.hasRemaining()){"Trailing Faster packet bytes."}
        return Batch(rows)
    }
}
