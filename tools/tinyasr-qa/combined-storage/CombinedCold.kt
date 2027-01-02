package com.studiosubtitle

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.nio.file.Files

// Fresh JVM per role. The seed uses real Android 9 AtomicFile; both successor roles use
// the real Android 15 implementation. Only neutral data, no device or network access.
private val p = StudioProject("subject", "", "Saved media", 0, StudioMode.AUDIO, "fixture-subject", 13)
private val n = p.copy(id="neighbor", title="Unrelated", fingerprint="fixture-neighbor", opened=7)
private val edits = listOf(Cue(10, 80, "Saved manual edit."), Cue(110, 240, "Second retained edit."))
private val raw = listOf(Cue(5, 72, "Original recognition."))
private val nextEdits = listOf(Cue(12, 75, "New edited A."), Cue(90, 180, "New edited B."))
private val nextRaw = listOf(Cue(12, 75, "New raw A."), Cue(90, 180, "New raw B."), Cue(190, 260, "New raw C."))
private val neighbor = listOf(Cue(21, 68, "Other subtitles."))
private val english = StudioEnglishTrack(studioCueFingerprint(edits), "fixture-offline", 2,
    edits.mapIndexed { i, c -> c.copy(text="Saved English "+i) })
private val audio = ByteArray(127) { (it * 11).toByte() } // Preservation sentinel, not playable input.
private fun bytes(cues:List<Cue>)=Subtitle.srt(cues,preserveRecognizerSpacing=true).toByteArray(Charsets.UTF_8)

fun main(args:Array<String>) {
    val (role, phase, rootPath)=args.toList()
    val root=File(rootPath); val ctx=Context(root);val store=StudioStore(ctx)
    val dir=File(ctx.filesDir,"studio/projects")
    fun file(suffix:String)=File(dir,p.id+suffix)
    fun commit(f:File,data:ByteArray) {
        val af=AtomicFile(f);val out=af.startWrite()
        try { out.write(data);af.finishWrite(out) } catch(t:Throwable){af.failWrite(out);throw t}
    }
    fun abandoned(f:File,text:String) {AtomicFile(f).startWrite().use{it.write(text.toByteArray())}}
    when(role){
        "seed" -> {
            store.save(p);store.save(n);store.saveCues(n.id,neighbor,true)
            store.saveCues(p.id,edits,true);store.saveEnglish(p.id,english);commit(file(".raw-ja.srt"),bytes(raw))
            store.audioFile(p).writeBytes(audio)
            if(phase!="legacyBefore")store.saveRecognitionTracks(p.id,edits,raw){}
            Files.move(file(".json").toPath(),file(".json.bak").toPath()) // Old rename before a new base exists.
            abandoned(file(".cues"),"[partial");abandoned(file(".en.cues"),"{partial");abandoned(file(".raw-ja.srt"),"partial raw")
            check(!file(".json").exists() && file(".json.bak").isFile)
            check(file(".raw-ja.srt.bak").readBytes().contentEquals(bytes(raw)))
        }
        "writer" -> {
            check(File(root,"armed").createNewFile())
            store.saveRecognitionTracks(p.id,nextEdits,nextRaw){}
            error("Writer returned without the required supervisor kill")
        }
        "reader" -> {
            val expectedEdits=if(phase=="selectedAfter")nextEdits else edits
            val expectedRaw=if(phase=="selectedAfter")nextRaw else raw
            check(store.projects()==listOf(p,n))
            val tracks=store.loadJapaneseState(p.id)
            check(tracks.saved && tracks.hasRaw && tracks.cues==expectedEdits)
            check(store.openRawJapaneseSrt(p.id)!!.use{it.readBytes()}.contentEquals(bytes(expectedRaw)))
            check(store.loadEnglish(p.id)==english && english.matches(expectedEdits)==(phase!="selectedAfter"))
            check(store.audioFile(p).readBytes().contentEquals(audio) && store.loadCues(n.id)==neighbor)
            val sel=file(".ja-head")
            val tag=if(sel.isFile)sel.readText() else "legacy"
            check(tag==when(phase){"legacyBefore"->"legacy";"selectedBefore"->"a";"selectedAfter"->"b";else->error("phase")})
            // Modern .new-only English can contain fully valid JSON and must still be invisible.
            val without=File(dir,"absent.en.cues")
            val savedEnglishBytes=file(".en.cues").readBytes()
            AtomicFile(without).startWrite().use{it.write(savedEnglishBytes)}
            check(store.loadEnglish("absent")==null && File(without.path+".new").isFile && !without.exists())
            // A valid, different .new replacement must not supersede the committed English.
            val alternate=english.copy(model="uncommitted-candidate",cues=listOf(Cue(10,80,"Other English.")))
            store.saveEnglish("template",alternate)
            val replacement=File(dir,"template.en.cues").readBytes()
            AtomicFile(file(".en.cues")).startWrite().use{it.write(replacement)}
            check(file(".en.cues.new").isFile && !replacement.contentEquals(savedEnglishBytes))
            check(StudioStore(ctx).loadEnglish(p.id)==english && file(".en.cues").readBytes().contentEquals(savedEnglishBytes))
            check(!file(".en.cues.new").exists())
            println("COLD-JOIN phase="+phase+" reader="+ProcessHandle.current().pid()+" selected="+tag+
                " edited="+expectedEdits.size+" raw="+expectedRaw.size+" English="+(if(english.matches(expectedEdits))"current" else "stale")+
                " metadata=restored neighbor=unchanged audio=unchanged EnglishNewOnly=ignored EnglishReplacement=rolled-back")
        }
        else->error("role")
    }
}
