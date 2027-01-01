package com.studiosubtitle

import android.content.Context
import android.util.AtomicFile
import java.io.File
import java.nio.file.Files

// Compiled together with the pre-selector product (ce806c1), not the corrected reader.
fun main(args:Array<String>){
    val root=File(args.single());check(root.mkdirs())
    val ctx=Context(root);val st=StudioStore(ctx);val disk=File(ctx.filesDir,"studio/projects")
    val a=StudioProject("audio","content://qa.invalid/audio","Audio project",0,StudioMode.AUDIO,"neutral-a",1)
    val b=StudioProject("import","","Import",-1,StudioMode.SUBTITLE_ONLY,"srt:neutral-b",2)
    val c=a.copy(id="empty",title="Silent media",fingerprint="neutral-c",opened=3)
    val orig=listOf(Cue(1,100,"Imported."))
    val edits=listOf(Cue(1,100,"Older manual edit."),Cue(101,260,"Second edit."))
    val raw=listOf(Cue(6,85,"  Completed raw. "))
    fun f(p:StudioProject,ext:String)=File(disk,p.id+ext)
    fun abandon(p:StudioProject,ext:String,partial:String){AtomicFile(f(p,ext)).startWrite().use{it.write(partial.toByteArray())}}
    for(p in listOf(a,b,c)){
        if(p.mode.subtitleOnly)st.storeSubtitleImport(p,orig)
        else{st.save(p);st.saveRawJapanese(p.id,if(p==a)raw else emptyList())}
        st.saveCues(p.id,edits,true)
        st.saveEnglish(p.id,StudioEnglishTrack(studioCueFingerprint(edits),"example",0,orig))
        if(!p.mode.subtitleOnly)abandon(p,".raw-ja.srt","1\n00:00:00,0")
        abandon(p,".cues","[partial");abandon(p,".en.cues","{partial")
        val meta=f(p,".json");Files.move(meta.toPath(),File(meta.path+".bak").toPath())
    }
    check(f(a,".raw-ja.srt.bak").readBytes().contentEquals(Subtitle.srt(raw,true).toByteArray()))
    check(f(c,".raw-ja.srt.bak").isFile && f(c,".raw-ja.srt.bak").length()==0L)
    check(!f(b,".raw-ja.srt").exists() && disk.listFiles()!!.none{it.name.endsWith(".ja-head")})
    println("OLD-WRITER projects=3 media=2 subtitle-import=1 metadata-backup-only=3 cue-and-English-backup=3 raw-complete=1 raw-committed-empty=1 selectors=0")
}
