package com.studiosubtitle

import android.content.Context
import android.util.AtomicFile
import java.io.File

// Fresh host JVM, exact corrected Store and verified Android 15 AtomicFile implementation.
fun main(args:Array<String>){
    val ctx=Context(File(args.single()));val st=StudioStore(ctx);val disk=File(ctx.filesDir,"studio/projects")
    val a=StudioProject("audio","content://qa.invalid/audio","Audio project",0,StudioMode.AUDIO,"neutral-a",1)
    val b=StudioProject("import","","Import",-1,StudioMode.SUBTITLE_ONLY,"srt:neutral-b",2)
    val c=a.copy(id="empty",title="Silent media",fingerprint="neutral-c",opened=3)
    val orig=listOf(Cue(1,100,"Imported."));val edits=listOf(Cue(1,100,"Older manual edit."),Cue(101,260,"Second edit."))
    val raw=Subtitle.srt(listOf(Cue(6,85,"  Completed raw. ")),true).toByteArray()
    fun f(p:StudioProject,ext:String)=File(disk,p.id+ext)
    st.storeSubtitleImport(b.copy(opened=8),orig) // no prior library enumeration
    check(st.projects().toSet()==setOf(a,b.copy(opened=8),c) && st.projects().size==3)
    for(p in listOf(a,b,c)){
        val state=st.loadJapaneseState(p.id)
        check(state.saved && state.cues==edits && state.hasRaw==(p==a))
        check(st.loadEnglish(p.id)!!.matches(edits))
    }
    check(st.openRawJapaneseSrt(b.id)==null && st.openRawJapaneseSrt(c.id)==null)
    check(disk.listFiles()!!.none{it.name.endsWith(".ja-head")})
    st.openRawJapaneseSrt(a.id)!!.use { old ->
        st.saveRecognitionTracks(a.id,orig,orig){}
        check(old.readBytes().contentEquals(raw))
    }
    check(st.loadCues(a.id)==orig && st.openRawJapaneseSrt(a.id)!!.use{it.readBytes()}.contentEquals(Subtitle.srt(orig,true).toByteArray()))
    check(!st.loadEnglish(a.id)!!.matches(st.loadCues(a.id)))
    val first=File(disk,"never-committed.json")
    AtomicFile(first).startWrite().use{it.write(f(a,".json").readBytes())}
    check(!first.exists() && File(first.path+".new").isFile && st.projects().size==3)
    val replacement=f(b,".json")
    AtomicFile(replacement).startWrite().use{it.write("{partial".toByteArray())}
    check(File(replacement.path+".new").isFile && st.projects().single{it.id==b.id}.opened==8L)
    check(st.loadCues(b.id)==edits && st.loadCues(c.id)==edits)
    println("COLD-READER projects=3 edited-cues=2-each English-current=3 old-raw=exact empty-raw=absent import-raw=absent selectors-on-open=0 rerun-English=stale old-descriptor=stable new-only=ignored replacement-new=ignored")
}
