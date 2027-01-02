package com.studiosubtitle

import android.content.Context
import android.os.FileUtils
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.Callable
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

// No Android execution, provider, real media, network, credentials, or model files.
private class Subject(val root: File) {
    val ctx = Context(root)
    val store = StudioStore(ctx)
    val disk = File(ctx.filesDir, "studio/projects")
    val p = StudioProject("subject", "", "Imported title", -1, StudioMode.SUBTITLE_ONLY, "srt:fixture", 1)
    val original = listOf(Cue(0,200,"Imported subtitle."))
    val edited = listOf(Cue(0,200,"Edited on the older app."), Cue(300,800,"Second edit."))
    val raw = Subtitle.srt(listOf(Cue(0,200,"  Raw Japanese source.  ")), true).toByteArray()
    val partial = "1\n00:00:00,000 --> ".toByteArray()
    val neighbor = p.copy(id="neighbor", title="Other", opened=0)
    fun file(suffix:String)=File(disk,p.id+suffix)
    fun backupOnly(f:File) = check(f.renameTo(File(f.path+".bak"))) {"could not stage backup-only fixture"}
    fun committed(f:File,bytes:ByteArray) {
        val af=AtomicFile(f);val output=af.startWrite();output.write(bytes);af.finishWrite(output)
    }
    fun interrupted(f:File,candidate:ByteArray) {
        // Android 9 moved the old base to .bak and exposed a partial new base.
        // Closing without finishWrite/failWrite leaves that known interrupted layout on disk.
        AtomicFile(f).startWrite().use{it.write(candidate)}
        check(File(f.path+".bak").exists() && f.readBytes().contentEquals(candidate))
    }
    fun seed() {
        store.storeSubtitleImport(p, original)
        store.saveCues(p.id, edited, verify=true)
        store.saveEnglish(p.id, StudioEnglishTrack(studioCueFingerprint(edited),"reference",0,listOf(Cue(0,200,"English."))))
        store.storeSubtitleImport(neighbor,original)
    }
    fun preserved() {
        val cold=StudioStore(ctx)
        check(cold.loadCues(neighbor.id)==original) {"unrelated project changed"}
        check(cold.loadEnglish(p.id)?.matches(edited)==true) {"English revision changed"}
        check(cold.loadCues(p.id)==edited) {"previously saved cue edits were replaced"}
    }
}
fun main(args:Array<String>) {
    val root=File(args.single())
    check(root.mkdirs())
    val failures=mutableListOf<String>()
    var total=0
    fun scenario(name:String,run:Subject.()->Unit) {
        total++
        try { Subject(File(root,name)).also{it.seed()}.run();println("PASS "+name) }
        catch(e:Exception){failures+=name;println("FAIL "+name+": "+e.message)}
    }
    scenario("metadata-backup-only-list"){
        backupOnly(file(".json"));File(disk,"uncommitted.json.new").writeBytes(file(".json.bak").readBytes())
        val records=StudioStore(ctx).projects()
        check(records.count{it.id==p.id}==1 && records.size==2) {"backup-only project absent from library"}
        check(records.first{it.id==p.id}==p);preserved()
    }
    scenario("identical-reimport-before-list"){
        backupOnly(file(".json"))
        val englishBytes=file(".en.cues").readBytes()
        val cold=StudioStore(ctx)
        cold.storeSubtitleImport(p.copy(opened=5),original)
        check(cold.projects().single{it.id==p.id}.opened==5L) {"reimport did not update metadata"}
        preserved();check(file(".en.cues").readBytes().contentEquals(englishBytes)) {"English bytes changed"}
    }
    scenario("raw-partial-base"){
        committed(file(".raw-ja.srt"),raw);interrupted(file(".raw-ja.srt"),partial)
        val cold=StudioStore(ctx)
        check(cold.loadJapaneseState(p.id).hasRaw)
        val bytes=cold.openRawJapaneseSrt(p.id)?.use{it.readBytes()}
        check(bytes!=null && bytes.contentEquals(raw)) {"export/cleanup source exposed abandoned partial raw"}
        preserved()
    }
    scenario("raw-backup-only"){
        committed(file(".raw-ja.srt"),raw);backupOnly(file(".raw-ja.srt"))
        val cold=StudioStore(ctx)
        check(cold.loadJapaneseState(p.id).hasRaw) {"previously committed raw hidden"}
        check(cold.openRawJapaneseSrt(p.id)!!.use{it.readBytes()}.contentEquals(raw))
        preserved()
    }
    scenario("empty-raw-backup-wins"){
        committed(file(".raw-ja.srt"),byteArrayOf());interrupted(file(".raw-ja.srt"),partial)
        val cold=StudioStore(ctx)
        check(!cold.loadJapaneseState(p.id).hasRaw && cold.openRawJapaneseSrt(p.id)==null) {"abandoned partial raw presented as completed output"}
        preserved()
    }
    scenario("metadata-and-cues-normal-rollback"){
        interrupted(file(".json"),"{partial".toByteArray());interrupted(file(".cues"),"[partial".toByteArray())
        val cold=StudioStore(ctx)
        check(cold.projects().count{it.id==p.id}==1);check(cold.loadJapaneseState(p.id).cues==edited)
        preserved()
    }
    scenario("absent-raw-new-and-versioned-isolation"){
        file(".raw-ja.srt.new").writeBytes(raw)
        check(store.openRawJapaneseSrt(p.id)==null) {"uncommitted modern .new exposed"}
        committed(file(".raw-ja.srt"),raw);backupOnly(file(".raw-ja.srt"))
        val old=store.openRawJapaneseSrt(p.id)
        // This case checks the versioned isolation separately; the other cases require old to exist.
        old.use{held->
            store.saveRecognitionTracks(p.id,original,original){}
            check(store.loadCues(p.id)==original)
            check(store.openRawJapaneseSrt(p.id)!!.use{it.readBytes()}.contentEquals(Subtitle.srt(original,true).toByteArray()))
            if(held!=null)check(held.readBytes().contentEquals(raw))
        }
        val tag=file(".ja-head").readText()
        val current=file(".ja-"+tag+".raw-ja.srt")
        backupOnly(current)
        try{store.loadJapaneseState(p.id);error("incomplete active pair silently fell back")}catch(_:java.io.IOException){}
        check(store.loadEnglish(p.id)?.matches(original)==false)
        check(store.loadCues(neighbor.id)==original)
    }
    scenario("two-store-list-does-not-rollback-writer"){
        val newer=p.copy(title="Latest committed title",opened=2)
        val writerName="qa-metadata-writer"
        val left=FutureTask(Callable{store.save(newer)})
        val right=FutureTask(Callable{StudioStore(ctx).projects().single{it.id==p.id}})
        val writer=Thread(left,writerName)
        val reader=Thread(right,"qa-metadata-reader")
        FileUtils.writer=writerName
        try {
            writer.start()
            check(FileUtils.atSync.await(8,TimeUnit.SECONDS)) {"writer did not reach pre-commit sync"}
            reader.start()
            val deadline=System.nanoTime()+TimeUnit.SECONDS.toNanos(8)
            while(!right.isDone && reader.state!=Thread.State.BLOCKED && System.nanoTime()<deadline)Thread.sleep(2)
            check(right.isDone || reader.state==Thread.State.BLOCKED) {"reader did not reach store"}
        } finally { FileUtils.resume.countDown();FileUtils.writer=null }
        left.get(8,TimeUnit.SECONDS)
        val observed=right.get(8,TimeUnit.SECONDS)
        check(observed==p || observed==newer) {"reader returned incomplete metadata"}
        check(StudioStore(ctx).projects().single{it.id==p.id}==newer) {"overlapping list rolled an acknowledged metadata write back"}
        preserved()
    }
    println("RESULT total="+total+" failures="+failures.size+" names="+failures.joinToString(","))
    check(failures.isEmpty()) {"legacy recovery regression"}
}
