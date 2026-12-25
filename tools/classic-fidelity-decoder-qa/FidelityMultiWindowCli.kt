package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import kotlin.math.abs

/** Nonproduction full-clip differential. No oracle seeks, segment ownership, final text or times
 * are fed to the native loop. A separately labelled frozen-input pass isolates scheduler logic. */
internal object FidelityMultiWindowCli {
    data class Dec(val ids:List<Int>,val ns:Double,val avg:Double)
    data class Event(val seek:Int,val frames:Int,val prompt:List<Int>,val dec:Dec,val skip:Boolean,val next:Int,
        val reset:Int,val hist:Int,val last:Double,val pending:List<Int>,val segs:List<StudioFidelityMultiWindow.Output>)
    private fun ids(s:String)=if(s=="-") emptyList() else s.split(',').map(String::toInt)
    private fun txt(s:String)=if(s=="-")"" else Base64.getDecoder().decode(s).toString(Charsets.UTF_8)
    private fun floats(f:File):FloatArray{
        val b=ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return FloatArray(b.remaining()).also{b.get(it)}
    }
    private fun verify(x:StudioFidelityMultiWindow,events:List<Event>,file:File,which:String,decode:(List<Int>)->String) {
        val rows=file.readLines().map{it.split('\t')};var i=0;var n=0;var words=0;var nd=0
        var maxWordP=0.0;var maxLP=0.0;var maxNS=0.0
        fun row(key:String)=rows[i++].also{check(it.first()==key)}
        fun near(a:Double,b:String,eps:Double)=abs(a-b.toDouble()).also{check(it<=eps){"$which numeric mismatch: $a vs $b (max $eps)"}}
        for(v in events){
            val r=row("WIN")
            check(v.seek==r[1].toInt()&&v.frames==r[2].toInt()&&v.prompt==ids(r[3])){"window input differs at "+v.seek}
            val want=ids(r[4]);check(v.dec.ids==want){"$which decoded window mismatch at seek "+v.seek+"; lengths "+v.dec.ids.size+"/"+want.size+"; first divergence "+(0 until minOf(v.dec.ids.size,want.size)).firstOrNull{v.dec.ids[it]!=want[it]}}
            maxNS=maxOf(maxNS,near(v.dec.ns,r[5],0.0001));maxLP=maxOf(maxLP,near(v.dec.avg,r[6],0.0001))
            check(v.skip==(r[7]=="1") && v.next==r[8].toInt()&&v.reset==r[9].toInt()&&v.hist==r[10].toInt())
            near(v.last,r[11],1e-12);check(v.pending==ids(r[12])&&v.segs.size==r[13].toInt())
            for(s in v.segs){
                val seg=row("SEG")
                check(s.id==seg[1].toInt()&&s.seek==seg[2].toInt()&&s.text==txt(seg[3])&&s.tokens==ids(seg[4]))
                near(s.start,seg[5],1e-12);near(s.end,seg[6],1e-12);check(s.words.size==seg[7].toInt())
                for(w in s.words){val re=row("W");check(w.text==txt(re[1]));near(w.start,re[2],1e-12);near(w.end,re[3],1e-12)
                    maxWordP=maxOf(maxWordP,near(w.prob,re[4],0.0001));words++}
                n++
            }
            nd+=v.pending.size
            println("MULTIWINDOW_STEP "+listOf(which,v.seek,v.frames,v.next,v.skip,v.dec.ids.size,v.pending.size,v.hist,v.last))
        }
        val r=row("FINAL");check(i==rows.size && x.history.size==r[2].toInt() &&
            decode(x.history.filter{it<50257})==txt(r[1]) && x.seek>=x.contentFrames && events.size>=2)
        check(x.history==x.segments.flatMap{it.tokens})
        println("VERIFIED_FULL_CLIP "+listOf(which,events.size,n,words,x.history.size,nd,events.count{it.skip},x.seek,maxNS,maxLP,maxWordP))
    }
    @JvmStatic fun main(args:Array<String>){
        val root=File(args.single());val d=File(root,"continuous")
        val original=floats(File(d,"pcm.f32"))
        val (scene,vad)=FidelityGroupTimelineCli.embedded(original)
        val span=StudioFidelityGroupTimeline.bounds(scene.size,16000,vad)!!
        val pcm=StudioFidelityGroupTimeline.audio(scene,span)
        check(pcm.contentEquals(original) && span.startSample==2000 && span.offset!=span.startSample/16000.0)
        val jni=StudioFidelityOpenAiMel.fromPcm(pcm)
        val torch=StudioFidelityOpenAiMel.Padded(pcm.size,floats(File(d,"mel-full.f32")))
        val backend=File(root,"align-cpu.txt").readText().trim()
        val lanes=when(backend){"aarch64 DEFAULT"->4;"aarch64 SVE256","x86_64 AVX2"->8;"x86_64 AVX512"->16;else->error("Unsupported CPU backend")}
        StudioFidelityTinyDecoder.use(File(root,"encoder.onnx"),File(root,"decoder.onnx")){m->
            StudioFidelityTinyAligner.use(File(root,"alignment.onnx"),File(root,"multilingual.tiktoken")){a->
                for(which in listOf("frozen-source-decisions","jni-mel-real-tiny","torch-mel-real-tiny")){
                    val x=StudioFidelityMultiWindow(jni.contentFrames)
                    val frozen=if(which=="frozen-source-decisions") File(d,"frozen.tsv").readLines().iterator() else null
                    val events=mutableListOf<Event>()
                    while(x.frames>0){
                        check(events.size<12){"Unexpected seek loop; no candidate."}
                        val seek=x.seek;val frames=x.frames;val prompt=x.prompt;val idx=x.segments.size
                        val raw=mutableListOf<StudioFidelityTinyAlignment.Word>()
                        var features:FloatArray?=null
                        val dec=if(frozen!=null){
                            val f=frozen.next().split('\t');check(f[0]=="INPUT")
                            repeat(f[4].toInt()){val w=frozen.next().split('\t');check(w[0]=="RAW")
                                raw+=StudioFidelityTinyAlignment.Word(txt(w[1]),ids(w[2]),w[3].toInt(),w[4].toInt(),w[5].toDouble())}
                            Dec(ids(f[1]),f[2].toDouble(),f[3].toDouble())
                        }else{
                            val window=(if(which=="jni-mel-real-tiny")jni else torch).window(seek)!!
                            check(window.framesRead==frames)
                            val state=m.encode(window.values);features=state
                            val out=StudioFidelityTinyBeam2.recognize(m,state,prompt.toIntArray(),1.0)
                            check(out.natural && out.result.padded==0){"Full original-clip decode did not naturally finalize."}
                            Dec(out.result.candidates[out.result.winner].ids,out.noSpeech,out.result.avgLogprob)
                        }
                        val skip=x.skip(dec.ns,dec.avg)
                        var pending=emptyList<Int>()
                        if(!skip){
                            val q=StudioFidelityWordPost.commit(dec.ids,seek,frames)
                            val rv=if(frozen!=null)raw else if(q.text.isEmpty())emptyList() else a.align(m,features!!,q.text.toIntArray(),frames,lanes).words
                            val post=StudioFidelityWordPost.attach(q,rv,x.lastSpeech)
                            x.commit(q,post,0.0,a::decodeText);pending=q.pending
                        }
                        events+=Event(seek,frames,prompt,dec,skip,x.seek,x.resetSince,x.history.size,x.lastSpeech,pending,x.segments.drop(idx))
                    }
                    check(frozen==null || !frozen.hasNext())
                    verify(x,events,File(d,"events.tsv"),which,a::decodeText)
                    val projected=events.flatMap{e-> e.segs.map{s->StudioFidelityGroupTimeline.Raw(s.start,s.end,s.text,e.dec.avg)} }
                    FidelityGroupTimelineCli.verify(File(d,"group.tsv"),projected,pcm,which)
                }
            }
        }
    }
}
