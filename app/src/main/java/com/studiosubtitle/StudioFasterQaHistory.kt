package com.studiosubtitle

import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.StandardCopyOption
import java.util.Base64
import java.util.UUID
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/** Independent app-private debug report; never a project cue file, raw SRT,
 * translation or export. Raw generated token bytes/IDs survive deferred text.
 */
internal object StudioFasterQaHistory {
    private const val maxBytes=2_000_000
    enum class Phase { RAW_CAPTURED, NO_SPEECH_PLAN, DEFERRED_RAW_TEXT, UNSAFE_TIMELINE, MISSING_JAPANESE_MERGE_PHASES }
    data class Window(val rawIds:List<Int>,val deferredIds:List<Int>,val utf8Base64:String)
    data class Report(val projectId:String,val sourceSamples:Long,val phase:Phase,val windows:List<Window>,
                      val committedJapanese:String) {
        val statusText:String get()=when(phase){
            Phase.RAW_CAPTURED->"Raw Japanese captured; source timing/cleanup not completed. No subtitles published."
            Phase.NO_SPEECH_PLAN->"No speech detected. No subtitles published."
            Phase.DEFERRED_RAW_TEXT->"Unfinished decoder text retained as raw QA. No subtitles published."
            Phase.UNSAFE_TIMELINE->"Raw text retained; source timing or coverage did not pass. No subtitles published."
            Phase.MISSING_JAPANESE_MERGE_PHASES->"Raw QA completed; Japanese merge phases remain unresolved. No subtitles published."
        }
        val rawDisplay:String get(){
            var incomplete=false
            val raw=windows.mapIndexed{i,w->
                val bytes=Base64.getDecoder().decode(w.utf8Base64)
                val text=strictText(bytes)
                if(text==null){incomplete=true;"[Window ${i+1}: incomplete UTF-8; exact raw bytes and token IDs retained.]"}
                else text
            }.joinToString("\n")
            return if(incomplete&&committedJapanese.isNotEmpty())raw+"\n\nCommitted Japanese diagnostic:\n"+committedJapanese else raw
        }
    }
    private fun strictText(bytes:ByteArray):String?=
        try{Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()}catch(_:CharacterCodingException){null}
    private fun validId(id:String)=id.length==64&&id.all{it in 'a'..'f'||it in '0'..'9'}
    private fun validate(r:Report){
        require(validId(r.projectId)&&r.sourceSamples in 1..120L*16000&&r.windows.size<=8)
        require(r.committedJapanese.toByteArray(Charsets.UTF_8).size<=524288)
        if(r.phase==Phase.NO_SPEECH_PLAN)require(r.windows.isEmpty()&&r.committedJapanese.isEmpty())
        else require(r.windows.isNotEmpty())
        if(r.phase==Phase.DEFERRED_RAW_TEXT)require(r.windows.any{it.deferredIds.isNotEmpty()})
        if(r.phase==Phase.UNSAFE_TIMELINE||r.phase==Phase.MISSING_JAPANESE_MERGE_PHASES)
            require(r.windows.all{it.deferredIds.isEmpty()})
        for(w in r.windows){
            require(w.rawIds.size<224&&w.rawIds.all{it in 0..51864}&&w.deferredIds.size<=w.rawIds.size&&
                w.rawIds.filter{it<50257}.takeLast(w.deferredIds.size)==w.deferredIds)
            require(w.utf8Base64.length<=87400&&Base64.getDecoder().decode(w.utf8Base64).size<=65536)
        }
    }
    fun fromSource(projectId:String,source:StudioClassicFasterQa.SourceQa,phase:Phase):Report{
        val raw=source.raw
        val windows=if(raw==null)emptyList() else{
            require(raw.hypotheses.size==raw.packet.rows.size){"Missing verified raw token-byte diagnostics."}
            raw.packet.rows.zip(raw.hypotheses).map{(r,h)->Window(r.rawIds.toList(),r.deferredText.toList(),
                Base64.getEncoder().encodeToString(h.bytes))}
        }
        val committed=raw?.compacted?.joinToString("\n"){s->s.words.joinToString(""){it.text}}?:""
        return Report(projectId,source.sourceSamples,phase,windows,committed).also(::validate)
    }
    fun fromDiagnostic(projectId:String,d:StudioClassicFasterQa.Diagnostic):Report =
        fromSource(projectId,d.source,Phase.valueOf(d.gate.name))
    fun file(root:File,id:String):File{
        require(validId(id));return File(root,"$id.faster-qa")
    }
    fun encode(r:Report):ByteArray{
        validate(r)
        val text=buildString{
            append("FQA1\t").append(r.projectId).append('\t').append(r.sourceSamples).append('\t')
                .append(r.phase.name).append('\t').append(r.windows.size).append('\t')
                .append(Base64.getEncoder().encodeToString(r.committedJapanese.toByteArray(Charsets.UTF_8))).append('\n')
            for(w in r.windows)append("R\t").append(w.rawIds.joinToString(",")).append('\t')
                .append(w.deferredIds.joinToString(",")).append('\t').append(w.utf8Base64).append('\n')
        }
        return text.toByteArray(Charsets.UTF_8).also{require(it.size in 1..maxBytes)}
    }
    fun decode(bytes:ByteArray):Report{
        require(bytes.size in 1..maxBytes)
        val text=requireNotNull(strictText(bytes));val lines=text.split('\n')
        require(lines.last().isEmpty()&&lines.size in 2..10)
        val h=lines.first().split('\t');require(h.size==6&&h[0]=="FQA1")
        val count=h[4].toIntOrNull();require(count!=null&&count in 0..8&&lines.size==count+2)
        fun ids(s:String)=if(s.isEmpty())emptyList()else s.split(',').map{requireNotNull(it.toIntOrNull())}
        val windows=lines.drop(1).dropLast(1).map{line->
            val p=line.split('\t');require(p.size==4&&p[0]=="R")
            Window(ids(p[1]),ids(p[2]),p[3])
        }
        return Report(h[1],requireNotNull(h[2].toLongOrNull()),Phase.valueOf(h[3]),windows,
            requireNotNull(strictText(Base64.getDecoder().decode(h[5])))).also(::validate)
    }

    /** Cancellation wins before commit. If commit already began, the atomic record
     * is completed and acknowledged; cancellation prevents any later checkpoint. */
    class CommitGate {
        private val cancelled=AtomicBoolean(false)
        private val state=AtomicInteger(0) // active, cancelled, committing
        fun cancel(){cancelled.set(true);state.compareAndSet(0,1)}
        internal fun <T> commit(block:()->T):T{
            if(!state.compareAndSet(0,2))throw CancellationException("Faster QA cancelled before checkpoint.")
            if(cancelled.get()){state.set(1);throw CancellationException("Faster QA cancelled before checkpoint.")}
            try{return block()} finally {state.set(if(cancelled.get())1 else 0)}
        }
    }
    fun publish(root:File,report:Report,gate:CommitGate,checkCancelled:()->Unit={}){
        checkCancelled()
        val bytes=encode(report);val destination=file(root,report.projectId)
        check(root.isDirectory||root.mkdirs())
        require(Files.isDirectory(root.toPath(),LinkOption.NOFOLLOW_LINKS))
        val stage=File(root,".${report.projectId}-${UUID.randomUUID()}.partial")
        check(stage.createNewFile())
        try{
            FileOutputStream(stage).use{out->
                var at=0
                while(at<bytes.size){
                    checkCancelled();val n=minOf(65536,bytes.size-at)
                    out.write(bytes,at,n);at+=n
                }
                out.fd.sync()
            }
            checkCancelled()
            gate.commit{
                Files.move(stage.toPath(),destination.toPath(),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING)
                check(destination.readBytes().contentEquals(bytes)){"Faster QA checkpoint could not be verified."}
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
