package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.LinkOption
import java.security.MessageDigest
import java.util.Base64

/**
 * Debug-only Fast job orchestration. The project id is the existing Studio hash
 * of the selected provider fingerprint, track and media mode; the small cached
 * WAV is independently SHA-256 sealed before planning/native dispatch and
 * immediately before each raw/final history atomic commit.
 * No ordinary subtitle, translation, preset or download writer is accepted.
 */
internal object StudioClassicFastProjectQa {
    data class Identity(val projectId:String,val fingerprint:String,val track:Int,val mode:String)
    private fun hex(bytes:ByteArray)=bytes.joinToString(""){"%02x".format(it)}
    fun validateIdentity(id:Identity){
        require(id.track>=0&&id.mode in listOf("VIDEO","AUDIO")&&id.fingerprint.isNotBlank())
        val expected=hex(MessageDigest.getInstance("SHA-256").digest(
            "${id.fingerprint}:${id.track}:${id.mode}".toByteArray(Charsets.UTF_8)))
        require(id.projectId==expected){"Fast QA project fingerprint, track or media mode differs."}
    }
    private data class Seal(val size:Long,val modified:Long,val sha256:String)
    private fun seal(file:File,check:()->Unit):Seal{
        check()
        val path=file.toPath()
        check(Files.isRegularFile(path,LinkOption.NOFOLLOW_LINKS)){"Fast QA cached audio is absent or unsafe."}
        val size=Files.size(path); val modified=file.lastModified()
        check(size in 1..16L*1024*1024){"Fast QA cached audio exceeds the bounded source file."}
        val hash=MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS).use{input->
            val buffer=ByteArray(65536);var done=0L
            while(done<size){
                check();val n=input.read(buffer,0,minOf(buffer.size.toLong(),size-done).toInt())
                check(n>0){"Fast QA cached audio was truncated."};hash.update(buffer,0,n);done+=n
            }
            check(input.read()==-1){"Fast QA cached audio grew."}
        }
        check(Files.size(path)==size&&file.lastModified()==modified){"Fast QA cached audio changed during verification."}
        return Seal(size,modified,hex(hash.digest()))
    }
    fun run(root:File,identity:Identity,sourceFile:File,samples:Long,sensitivity:StudioClassicFastPlan.Sensitivity,
        read:(Long,Int)->FloatArray,firstVad:()->File,largeV2:File,secondSilero:()->File,
        gate:StudioFasterQaHistory.CommitGate,currentProject:()->Unit,checkCancelled:()->Unit={},
        onScene:(Int,Int)->Unit={_,_->},onCheckpoint:(StudioFastQaHistory.Report,Boolean)->Unit={_,_->}):StudioClassicFastTiming.Result =
        runWith(root,identity,sourceFile,samples,sensitivity,gate,currentProject,checkCancelled,
            prepare={StudioClassicFastPlan.prepare(samples,read,firstVad(),sensitivity,checkCancelled)},
            decode={prepared->StudioClassicFastPlan.runSensitivityQa(prepared,checkCancelled){profile,scene,windows->
                onScene(scene.slice.index,prepared.scenes.size)
                StudioClassicFasterNative.decodeSensitivityVerified(largeV2,windows,profile,checkCancelled)
            }},
            finish={prepared,raw->StudioClassicFastTiming.finish(prepared,raw,secondSilero,checkCancelled)},
            onCheckpoint=onCheckpoint)
    /** Internal test/host transport seam only. App run() always calls the genuine
     * sensitivity JNI under exact native model lease for each nonempty scene. */
    internal fun runWith(root:File,identity:Identity,sourceFile:File,samples:Long,sensitivity:StudioClassicFastPlan.Sensitivity,
        gate:StudioFasterQaHistory.CommitGate,currentProject:()->Unit,checkCancelled:()->Unit,
        prepare:()->StudioClassicFastPlan.Prepared,
        decode:(StudioClassicFastPlan.Prepared)->List<StudioClassicFastPlan.RawScene<StudioClassicFasterNative.SensitivityRawQa>>,
        finish:(StudioClassicFastPlan.Prepared,List<StudioClassicFastPlan.RawScene<StudioClassicFasterNative.SensitivityRawQa>>)->StudioClassicFastTiming.Result,
        onCheckpoint:(StudioFastQaHistory.Report,Boolean)->Unit={_,_->}):StudioClassicFastTiming.Result{
        checkCancelled();validateIdentity(identity)
        require(samples in 1..StudioClassicFasterPlan.maxQaSamples)
        currentProject()
        val original=seal(sourceFile,checkCancelled)
        fun verify(){
            checkCancelled();currentProject()
            check(seal(sourceFile,checkCancelled)==original){"Fast QA audio changed. The previous diagnostic was retained."}
            checkCancelled();currentProject()
        }
        val plan=prepare()
        require(plan.sourceSamples==samples&&plan.sensitivity==sensitivity){"Fast QA plan source or selected sensitivity differs."}
        verify()
        val raw=decode(plan)
        checkCancelled()
        return StudioFastQaHistory.checkpointThenFinishIndependent(root,identity.projectId,plan,raw,gate,checkCancelled,
            beforeCommit=::verify,onCheckpoint=onCheckpoint){finish(plan,raw)}
    }
    fun statusText(r:StudioFastQaHistory.Report):String {
        val counts=r.scenes.groupingBy{it.phase}.eachCount()
        val statuses=StudioFastQaHistory.Phase.entries.mapNotNull{p->counts[p]?.let{n->
            "$n "+when(p){
                StudioFastQaHistory.Phase.RAW_CAPTURED->"raw pending"
                StudioFastQaHistory.Phase.NO_SPEECH_PLAN->"silent"
                StudioFastQaHistory.Phase.DEFERRED_RAW_TEXT->"unfinished raw"
                StudioFastQaHistory.Phase.UNSAFE_TIMELINE->"unsafe timing"
                StudioFastQaHistory.Phase.MISSING_JAPANESE_MERGE_PHASES->"Japanese cleanup blocked"
            }
        }}
        return "Fast (${r.sensitivity.name.lowercase(java.util.Locale.ROOT)}) · ${r.scenes.size} scenes · "+statuses.joinToString(" · ")+". No subtitles published."
    }
    /** Bounded preview only; every original byte and ID remains in the atomic FAS1 report. */
    fun rawDisplay(r:StudioFastQaHistory.Report):String = r.scenes.joinToString("\n\n"){scene->
        val slice=scene.slice
        val text=if(scene.windows.isEmpty())"[No speech detected]" else scene.windows.mapIndexed{i,w->
            try{
                Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(Base64.getDecoder().decode(w.utf8Base64))).toString()
            }catch(_:java.nio.charset.CharacterCodingException){"[Window ${i+1}: incomplete UTF-8; exact raw bytes retained]"}
        }.joinToString("\n")
        val n=text.codePointCount(0,text.length)
        val preview=if(n>480)text.substring(0,text.offsetByCodePoints(0,480))+"… [preview capped; full raw kept]" else text
        "Scene ${slice.index+1} · ${slice.asrOffsetSeconds}–${slice.asrEndSeconds}s\n"+preview
    }
}
