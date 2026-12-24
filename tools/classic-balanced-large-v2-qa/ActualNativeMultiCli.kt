package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

/** Host QA only, licensed neutral 9s FLEURS fixture. Actual verified native JNI path;
 * local captures reserialize parsed native metadata (not synthetic or model weights).
 */
object ActualNativeMultiCli {
    private fun sha(bytes:ByteArray)=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
    private fun capture(a:StudioClassicCommittedAlignment.Result):ByteArray{
        val g=a.generation;val p=a.plan
        val ctl=20+4*g.ids.size
        val b=ByteBuffer.allocate(32+ctl+4*a.probabilities.size+8*a.path.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0x32415443).putInt(ctl).putInt(a.frames)
           .putInt(if(p==null)0 else if(p.terminal)3 else 1).putInt(p?.nextFrame?:0).putInt(p?.text?.size?:0)
           .putInt(a.probabilities.size).putInt(a.path.size)
        b.putInt(0x314c5443).putInt(if(g.capped)1 else if(g.noSpeech)2 else 0).putInt(g.ids.size).putFloat(g.score).putFloat(g.noSpeechProbability)
        g.ids.forEach{b.putInt(it)};a.probabilities.forEach{b.putFloat(it)};a.path.forEach{(r,c)->b.putInt(r).putInt(c)}
        check(!b.hasRemaining());check(StudioClassicCommittedAlignment.parse(b.array(),a.frames)==a)
        return b.array()
    }
    @JvmStatic fun main(args:Array<String>){
        require(args.size==4&&args[2] in listOf("short","multi","distinct"))
        val source=File(args[1]).toPath()
        val distinct=args[2]=="distinct"
        require(Files.isRegularFile(source,LinkOption.NOFOLLOW_LINKS)&&Files.size(source)==(if(distinct)2755200L else 576000L))
        val bytes=Files.readAllBytes(source)
        require(sha(bytes)==(if(distinct)"8bbe00f0d69a3996e6e7034c5949baf76c446af4c084e5c8bbb855c7d902b329" else "826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd"))
        val clip=FloatArray(bytes.size/4);ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(clip)
        require(clip.all{it.isFinite()&&it in -1f..1f})
        val short=args[2]=="short"
        val pcm=if(short||distinct)clip else FloatArray(656000).also{
            for(at in listOf(0,160000,320000,512000))clip.copyInto(it,at)
        }
        val spans=if(short||distinct)listOf(StudioClassicSpeechMap.Span(0,clip.size.toLong())) else listOf(
            StudioClassicSpeechMap.Span(0,480000),StudioClassicSpeechMap.Span(512000,656000))
        val out=File(args[3]).toPath();Files.createDirectory(out)
        fun save(name:String,data:ByteArray){Files.write(out.resolve(name),data,StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE)}
        val start=System.nanoTime();var window=0
        val result=StudioClassicBalancedNative.withCommittedSessionVerified(File(args[0])){ session->
            println("ACTUAL_MODEL_SESSION_OPEN mode="+args[2]+" seconds="+((System.nanoTime()-start)/1e9))
            StudioClassicBalancedMultiTrial.run(pcm.size.toLong(),spans,{at,n->
                println("READ at="+at+" samples="+n)
                pcm.copyOfRange(at.toInt(),at.toInt()+n)
            },{ input->
                val t=System.nanoTime();val r=session.decode(input);window++
                val b=capture(r.raw);save("window-$window.cta2",b)
                if(args[2]=="multi" && r.raw.plan?.terminal==true){
                    val wave=ByteBuffer.allocate(input.size*4).order(ByteOrder.LITTLE_ENDIAN)
                    wave.asFloatBuffer().put(input);save("terminal-window.f32",wave.array())
                }
                val p=r.raw.plan
                println("NATIVE_WINDOW "+window+" frames="+r.raw.frames+" generated="+r.raw.generation.ids.size+
                    " accepted="+(p?.text?.size)+" pending="+(p?.pending?.size)+" terminal="+p?.terminal+
                    " tentative="+p?.nextFrame+" rawWords="+r.words.size+" pairs="+r.raw.path.size+
                    " seconds="+((System.nanoTime()-t)/1e9)+" captureSha="+sha(b)+" noSpeechProb="+r.raw.generation.noSpeechProbability)
                r
            },progress={at,total->println("MEASURED_PROGRESS "+at+"/"+total)})
        }
        println("ACTUAL_RESULT status="+result.status+" reason="+result.reason+" windows="+result.windows+
            " committedTokens="+result.committedTokens+" consumedFrames="+result.consumedFrames+
            " cues="+result.cues.size+" totalSeconds="+((System.nanoTime()-start)/1e9))
        if(result.status==StudioClassicBalancedMultiTrial.Status.COMPLETE){
            require(result.cues.isNotEmpty()&&result.srt.isNotEmpty())
            val srt=result.srt.toByteArray(Charsets.UTF_8)
            save("actual.srt",srt)
            println("ACTUAL_SRT_SHA "+sha(srt)+" bounds="+result.cues.map{it.startMs to it.endMs})
        }else check(result.cues.isEmpty()&&result.srt.isEmpty())
    }
}
