package com.studiosubtitle

import java.io.File
import java.util.Base64
import kotlin.math.abs

/** Reads Python-observed source decisions after native inference; no oracle state reaches the decoder. */
internal object FidelityGroupTimelineCli {
    private val f=StudioFidelityGroupTimeline
    private fun txt(s:String)=if(s=="-")"" else Base64.getDecoder().decode(s).toString(Charsets.UTF_8)
    private fun raw(r:List<String>)=StudioFidelityGroupTimeline.Raw(r[1].toDouble(),r[2].toDouble(),txt(r[4]),r[3].toDouble())
    fun embedded(source:FloatArray):Pair<FloatArray,List<Pair<Double,Double>>> {
        val a=.125047;val b=a+43.05
        require(source.size==688800)
        val scene=FloatArray(691123);source.copyInto(scene,2000)
        return scene to listOf(a to a+.01,b-.05 to b)
    }
    fun verify(file:File,actual:List<StudioFidelityGroupTimeline.Raw>?=null,pcm:FloatArray?=null,label:String="synthetic"){
        val input=file.readLines().map{it.split('\t')};var pos=0;var groups=0;var kept=0;var cues=0;var cases=0;var delta=0.0
        val syntheticPcm=FloatArray(160000) { it.toFloat() };var actualKept=-1;var actualCues=-1
        fun peek()=input[pos][0]
        fun row(k:String)=input[pos++].also{check(it[0]==k){"Expected $k, got "+it[0]+" at "+pos}}
        while(pos<input.size){
            val h=row("CASE");val num=h[1].toInt();val real=num==60;val gate=StudioFidelityGroupTimeline.Gate(h[2]=="1",h[3].toDoubleOrNull(),h[4].toDouble(),h[5]=="1",h[6].toDouble())
            val scenes=mutableListOf<StudioFidelityGroupTimeline.Scene>()
            while(peek()=="SCENE"){
                val sr=row("SCENE");val keep=mutableListOf<StudioFidelityGroupTimeline.Raw>()
                val scene=if(real) embedded(requireNotNull(pcm)).first else syntheticPcm
                check(scene.size==sr[2].toInt())
                while(peek()=="GROUP"){
                    val g=row("GROUP");val a=g[1].toDouble();val b=g[2].toDouble()
                    val parts=if(g[3]=="1")listOf(a to a+.01,b-.05 to b) else emptyList()
                    val records=mutableListOf<StudioFidelityGroupTimeline.Raw>()
                    while(peek()=="RAW") records+=raw(row("RAW"))
                    if(real) records.addAll(requireNotNull(actual))
                    val saved=records.toList();var calls=0
                    val packet=f.runGroup(scene,16000,parts,gate,{audio->
                        calls++
                        if(real)check(audio.contentEquals(requireNotNull(pcm))) else {
                            val lo=g[4].toInt();check(audio.size==g[5].toInt()-lo && audio.indices.all{audio[it]==(lo+it).toFloat()})
                        }
                        records
                    },{it})
                    check(calls==if(parts.isEmpty())0 else 1)
                    if(parts.isNotEmpty())check(packet.diagnostic===records && packet.span!!.startSample==g[4].toInt() && packet.span!!.endSample==g[5].toInt())
                    check(saved==records)
                    val v=packet.output;val want=mutableListOf<StudioFidelityGroupTimeline.Raw>()
                    while(peek()=="KEEP") want+=raw(row("KEEP"))
                    val counters=row("COUNTS");check(v.logprob==counters[1].toInt() && v.nonverbal==counters[2].toInt()){"rejection counts differ in case "+num}
                    check(v.rows.size==want.size){"kept size differs in case "+num}
                    for((k,r) in v.rows.withIndex()){
                        val w=want[k];val d=abs(r.avg-w.avg);delta=maxOf(delta,d)
                        check(r.start==w.start && r.end==w.end && r.text==w.text && d<=if(real).0001 else 0.0){"kept row differs in case "+num}
                    }
                    groups++;kept+=v.rows.size;keep.addAll(v.rows)
                }
                row("ENDSCENE");scenes+=StudioFidelityGroupTimeline.Scene(sr[1].toDouble(),keep)
                if(real)actualKept=keep.size
            }
            val got=f.stitch(scenes);val expected=mutableListOf<StudioFidelityGroupTimeline.Cue>()
            while(peek()=="CUE"){val r=row("CUE");expected+=StudioFidelityGroupTimeline.Cue(r[1].toLong(),r[2].toLong(),txt(r[3]))}
            check(got==expected){"stitched cues differ in case "+num+" at "+got.zip(expected).indexOfFirst{it.first!=it.second}}
            if(real)actualCues=got.size
            row("END");cues+=got.size;cases++
        }
        check(cases==if(actual==null)60 else 61);check(!f.exportEnabled)
        println("VERIFIED_GROUP_TIMELINE lane=$label cases=$cases groups=$groups kept=$kept cues=$cues actualKept=$actualKept actualCues=$actualCues maxAvgDelta=$delta")
    }
    @JvmStatic fun main(args:Array<String>)=verify(File(args.single()))
}
