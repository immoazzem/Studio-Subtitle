package com.studiosubtitle

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.UUID

/** Separate, app-private Fast QA checkpoint. No ordinary project cue, Faster FQA1,
 * Japanese/English SRT or export path is written. Each scene (including silence)
 * retains exact raw bytes, generated/deferred IDs, physical and historical bounds,
 * selected sensitivity and nullable observed eligibility flags.
 */
internal object StudioFastQaHistory {
    private const val magic=0x46415331 // FAS1, independent of Faster FQA1
    private const val maxBytes=36*1024*1024
    enum class Phase { RAW_CAPTURED, NO_SPEECH_PLAN, DEFERRED_RAW_TEXT, UNSAFE_TIMELINE, MISSING_JAPANESE_MERGE_PHASES }
    data class Window(val offsetSamples:Long,val sampleCount:Int,val rawIds:List<Int>,
                      val deferredIds:List<Int>,val utf8Base64:String)
    data class Scene(val slice:StudioClassicFastPlan.Slice,val phase:Phase,val windows:List<Window>,
        val committedJapanese:String,val timelineCoverage:Boolean?=null,val timelineBounds:Boolean?=null,
        val regroupCoverage:Boolean?=null,val regroupBounds:Boolean?=null,
        val prefixCoverage:Boolean?=null,val prefixBounds:Boolean?=null)
    data class Report(val projectId:String,val sourceSamples:Long,val sensitivity:StudioClassicFastPlan.Sensitivity,val scenes:List<Scene>,
                      val preDialogueOffsetBounds:Boolean?=null){
        val subtitleExportAllowed get()=false
    }
    private fun validId(id:String)=id.length==64&&id.all{it in 'a'..'f'||it in '0'..'9'}
    private fun checkedBytes(window:Window):ByteArray{
        require(window.utf8Base64.length<=87400)
        return Base64.getDecoder().decode(window.utf8Base64).also{require(it.size<=65536)}
    }
    private fun validate(r:Report){
        require(validId(r.projectId)&&r.sourceSamples in 1..StudioClassicFasterPlan.maxQaSamples&&
            r.scenes.size in 1..32&&r.scenes.map{it.slice.index}==r.scenes.indices.toList())
        // Input adapter admits 1 ms boundary variation before historical 1 ms
        // ties-even rounding and integer sample truncation. Keep exact declared
        // source and extracted bounds, including <= 2 ms + one sample discrepancy.
        require(r.scenes.first().slice.startSample==0L&&r.scenes.last().slice.endSample in (r.sourceSamples-33).coerceAtLeast(1)..r.sourceSamples)
        require(r.scenes.zipWithNext().all{(a,b)->a.slice.startSample<=b.slice.startSample&&a.slice.endSample>=b.slice.startSample-33})
        if(r.preDialogueOffsetBounds==null)require(r.scenes.all{it.phase==Phase.RAW_CAPTURED||it.phase==Phase.NO_SPEECH_PLAN})
        else require(r.scenes.none{it.phase==Phase.RAW_CAPTURED})
        if(r.preDialogueOffsetBounds==true)require(r.scenes.all{it.phase==Phase.NO_SPEECH_PLAN||
            (it.regroupCoverage==true&&it.regroupBounds==true)})
        for(scene in r.scenes){
            val s=scene.slice
            require(s.asrOffsetSeconds.isFinite()&&s.asrEndSeconds.isFinite()&&s.asrOffsetSeconds>=0.0&&
                s.asrEndSeconds>s.asrOffsetSeconds&&s.asrEndSeconds<=120.351&&
                Math.rint(s.asrOffsetSeconds*1000)/1000==s.asrOffsetSeconds&&
                Math.rint(s.asrEndSeconds*1000)/1000==s.asrEndSeconds&&
                s.startSample==(s.asrOffsetSeconds*16000).toLong()&&
                s.endSample==(s.asrEndSeconds*16000).toLong().coerceAtMost(r.sourceSamples)&&s.startSample in 0 until s.endSample)
            val flags=listOf(scene.timelineCoverage,scene.timelineBounds,scene.regroupCoverage,scene.regroupBounds,scene.prefixCoverage,scene.prefixBounds)
            require(flags[0]==null||flags[1]!=null)
            require(flags[0]!=null||flags[1]==null)
            require(flags[2]==null||flags[3]!=null)
            require(flags[2]!=null||flags[3]==null)
            require(flags[4]==null||flags[5]!=null)
            require(flags[4]!=null||flags[5]==null)
            if(flags[2]!=null)require(flags.take(2).all{it==true})
            if(flags[4]!=null)require(flags.take(4).all{it==true})
            require(scene.windows.size<=8&&scene.committedJapanese.toByteArray(Charsets.UTF_8).size<=524288)
            when(scene.phase){
                Phase.NO_SPEECH_PLAN->require(scene.windows.isEmpty()&&scene.committedJapanese.isEmpty()&&flags.all{it==null})
                Phase.RAW_CAPTURED->require(scene.windows.isNotEmpty()&&flags.all{it==null})
                Phase.DEFERRED_RAW_TEXT->require(scene.windows.any{it.deferredIds.isNotEmpty()}&&flags.all{it==null})
                Phase.UNSAFE_TIMELINE->require(scene.windows.isNotEmpty()&&scene.windows.all{it.deferredIds.isEmpty()}&&flags.any{it==false})
                Phase.MISSING_JAPANESE_MERGE_PHASES->require(scene.windows.isNotEmpty()&&scene.windows.all{it.deferredIds.isEmpty()}&&flags.all{it==true})
            }
            if(scene.windows.isNotEmpty()){
                val geometry=scene.windows.map{StudioClassicFasterPacket.Geometry(it.offsetSamples,it.sampleCount)}
                StudioClassicFasterPacket.validateGeometry(geometry)
                require(scene.windows.sumOf{it.sampleCount.toLong()}<=s.sampleCount)
            }
            for(w in scene.windows){
                require(w.rawIds.size<224&&w.rawIds.all{it in 0..51864}&&w.deferredIds.size<=w.rawIds.size&&
                    w.rawIds.filter{it<50257}.takeLast(w.deferredIds.size)==w.deferredIds)
                checkedBytes(w)
            }
        }
    }
    private fun scene(slice:StudioClassicFastPlan.Slice,source:StudioClassicFasterQa.SourceQa,
                      phase:Phase,result:StudioClassicFasterQa.Diagnostic?=null):Scene {
        val raw=source.raw
        val windows=raw?.let{
            require(it.hypotheses.size==it.packet.rows.size)
            it.packet.rows.zip(it.hypotheses).map{(r,h)->Window(r.geometry.offsetSamples,r.geometry.sampleCount,
                r.rawIds.toList(),r.deferredText.toList(),Base64.getEncoder().encodeToString(h.bytes))}
        }.orEmpty()
        val committed=raw?.compacted?.joinToString("\n"){s->s.words.joinToString(""){it.text}}.orEmpty()
        val t=result?.sourceTimeline;val g=result?.rawRegroup;val j=result?.japanesePrefix
        return Scene(slice,phase,windows,committed,t?.allTextCovered,t?.sourceBoundariesValid,
            g?.complete,g?.sourceBoundariesValid,j?.rawCoverageValid,j?.sourceBoundariesValid)
    }
    fun capture(projectId:String,prepared:StudioClassicFastPlan.Prepared,
        raw:List<StudioClassicFastPlan.RawScene<StudioClassicFasterNative.SensitivityRawQa>>,checkCancelled:()->Unit={}):Report{
        val scenes=StudioClassicFastTiming.sources(prepared,raw,checkCancelled).map{(s,v)->
            checkCancelled()
            scene(s,v,if(v.raw==null)Phase.NO_SPEECH_PLAN else Phase.RAW_CAPTURED)
        }
        return Report(projectId,prepared.sourceSamples,prepared.sensitivity,scenes).also(::validate)
    }
    fun fromResult(projectId:String,r:StudioClassicFastTiming.Result):Report =
        Report(projectId,r.sourceSamples,r.sensitivity,r.scenes.map{
            scene(it.slice,it.diagnostic.source,Phase.valueOf(it.diagnostic.gate.name),it.diagnostic)
        },r.historicalOffsetDiagnostic.priorGeometryValid).also(::validate)

    /** Debug-only transaction sequence: raw first, finish from the same checked
     * data next, then replace only after success with matching scene identity.
     * Detector errors/cancellation leave the initial atomic raw checkpoint.
     * No entry point in normal jobs or a subtitle writer calls this.
     */
    fun checkpointThenFinish(root:File,projectId:String,prepared:StudioClassicFastPlan.Prepared,
        raw:List<StudioClassicFastPlan.RawScene<StudioClassicFasterNative.SensitivityRawQa>>,
        secondSilero:()->File,gate:StudioFasterQaHistory.CommitGate,checkCancelled:()->Unit={}):StudioClassicFastTiming.Result =
        checkpointThenFinishIndependent(root,projectId,prepared,raw,gate,checkCancelled){
            StudioClassicFastTiming.finish(prepared,raw,secondSilero,checkCancelled)
        }
    internal fun checkpointThenFinishIndependent(root:File,projectId:String,prepared:StudioClassicFastPlan.Prepared,
        raw:List<StudioClassicFastPlan.RawScene<StudioClassicFasterNative.SensitivityRawQa>>,
        gate:StudioFasterQaHistory.CommitGate,checkCancelled:()->Unit={},beforeCommit:()->Unit={},
        onCheckpoint:(Report,Boolean)->Unit={_,_->},finish:()->StudioClassicFastTiming.Result):StudioClassicFastTiming.Result{
        val first=capture(projectId,prepared,raw,checkCancelled)
        publishChecked(root,first,gate,checkCancelled,beforeCommit)
        onCheckpoint(first,false)
        checkCancelled()
        val result=finish()
        val last=fromResult(projectId,result)
        require(first.sourceSamples==last.sourceSamples&&first.sensitivity==last.sensitivity&&
            first.scenes.map{it.copy(phase=Phase.RAW_CAPTURED)}==last.scenes.map{
                it.copy(phase=Phase.RAW_CAPTURED,timelineCoverage=null,timelineBounds=null,
                    regroupCoverage=null,regroupBounds=null,prefixCoverage=null,prefixBounds=null)
            }){"Fast finished diagnostic differs from its retained raw input."}
        publishChecked(root,last,gate,checkCancelled,beforeCommit)
        onCheckpoint(last,true)
        return result
    }

    private fun DataOutputStream.bytes(b:ByteArray){writeInt(b.size);write(b)}
    private fun DataInputStream.bytes(max:Int):ByteArray{
        val n=readInt();require(n in 0..max&&n<=available())
        return ByteArray(n).also{readFully(it)}
    }
    private fun DataOutputStream.str(s:String)=bytes(s.toByteArray(Charsets.UTF_8))
    private fun DataInputStream.str(max:Int)=Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes(max))).toString()
    private fun DataOutputStream.ids(ids:List<Int>){writeInt(ids.size);ids.forEach(::writeInt)}
    private fun DataInputStream.ids():List<Int>{
        val n=readInt();require(n in 0..223&&n<=available()/4)
        return List(n){readInt()}
    }
    private fun DataOutputStream.flag(value:Boolean?)=writeByte(when(value){null->0;false->1;true->2})
    private fun DataInputStream.flag():Boolean?=when(readUnsignedByte()){0->null;1->false;2->true;else->error("Invalid Fast diagnostic flag")}
    fun encode(r:Report):ByteArray {
        validate(r)
        val bytes=ByteArrayOutputStream()
        DataOutputStream(bytes).use{out->
            out.writeInt(magic);out.str(r.projectId);out.writeLong(r.sourceSamples);out.str(r.sensitivity.name)
            out.flag(r.preDialogueOffsetBounds);out.writeInt(r.scenes.size)
            for(scene in r.scenes){
                val s=scene.slice
                out.writeInt(s.index);out.writeDouble(s.asrOffsetSeconds);out.writeDouble(s.asrEndSeconds);out.writeLong(s.startSample);out.writeLong(s.endSample)
                out.str(scene.phase.name);out.str(scene.committedJapanese)
                for(f in listOf(scene.timelineCoverage,scene.timelineBounds,scene.regroupCoverage,scene.regroupBounds,scene.prefixCoverage,scene.prefixBounds))out.flag(f)
                out.writeInt(scene.windows.size)
                for(w in scene.windows){
                    out.writeLong(w.offsetSamples);out.writeInt(w.sampleCount);out.ids(w.rawIds);out.ids(w.deferredIds);out.bytes(checkedBytes(w))
                }
            }
        }
        return bytes.toByteArray().also{require(it.size in 1..maxBytes)}
    }
    fun decode(bytes:ByteArray):Report {
        require(bytes.size in 1..maxBytes)
        DataInputStream(ByteArrayInputStream(bytes)).use{input->
            require(input.readInt()==magic)
            val id=input.str(64);val count=input.readLong()
            val sensitivity=StudioClassicFastPlan.Sensitivity.valueOf(input.str(24));val final=input.flag()
            val n=input.readInt();require(n in 1..32)
            val scenes=List(n){
                val slice=StudioClassicFastPlan.Slice(input.readInt(),input.readDouble(),input.readDouble(),input.readLong(),input.readLong())
                val phase=Phase.valueOf(input.str(40));val committed=input.str(524288)
                val flags=List(6){input.flag()};val nw=input.readInt();require(nw in 0..8)
                val windows=List(nw){Window(input.readLong(),input.readInt(),input.ids(),input.ids(),
                    Base64.getEncoder().encodeToString(input.bytes(65536)))}
                Scene(slice,phase,windows,committed,flags[0],flags[1],flags[2],flags[3],flags[4],flags[5])
            }
            require(input.available()==0)
            return Report(id,count,sensitivity,scenes,final).also(::validate)
        }
    }
    fun file(root:File,id:String):File{require(validId(id));return File(root,"$id.classic-fast-qa")}
    fun publish(root:File,r:Report,gate:StudioFasterQaHistory.CommitGate,checkCancelled:()->Unit={}) =
        publishChecked(root,r,gate,checkCancelled,{})
    private fun publishChecked(root:File,r:Report,gate:StudioFasterQaHistory.CommitGate,checkCancelled:()->Unit,beforeCommit:()->Unit){
        checkCancelled()
        val bytes=encode(r);val destination=file(root,r.projectId)
        check(root.isDirectory||root.mkdirs())
        require(Files.isDirectory(root.toPath(),LinkOption.NOFOLLOW_LINKS))
        val stage=File(root,".${r.projectId}-${UUID.randomUUID()}.fast-partial")
        check(stage.createNewFile())
        try{
            FileOutputStream(stage).use{out->
                var at=0
                while(at<bytes.size){
                    checkCancelled();val n=minOf(65536,bytes.size-at);out.write(bytes,at,n);at+=n
                }
                out.fd.sync()
            }
            checkCancelled()
            beforeCommit()
            gate.commit{
                Files.move(stage.toPath(),destination.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
                check(destination.readBytes().contentEquals(bytes)){"Fast QA checkpoint could not be verified."}
            }
        }finally{stage.delete()}
    }
    fun load(root:File,id:String):Report?{
        val f=file(root,id)
        if(!f.exists())return null
        require(Files.isRegularFile(f.toPath(),LinkOption.NOFOLLOW_LINKS)&&f.length() in 1..maxBytes.toLong())
        return decode(f.readBytes()).also{require(it.projectId==id)}
    }
}
