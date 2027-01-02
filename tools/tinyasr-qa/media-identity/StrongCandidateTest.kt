package com.studiosubtitle
import java.io.*
import java.security.MessageDigest

data class Uri(val value:String) { override fun toString()=value }
object OpenableColumns { const val SIZE="_size" }
object DocumentsContract { object Document { const val COLUMN_LAST_MODIFIED="last_modified" } }
class Cursor(val v:String?): AutoCloseable {
    fun moveToFirst()=true
    fun isNull(i:Int)=v==null
    fun getString(i:Int)=v!!
    override fun close(){}
}
class Afd(val path:File,val declaredLength:Long,val length:Long,val startOffset:Long,val closed:()->Unit): AutoCloseable {
    fun createInputStream()=FileInputStream(path).also{it.channel.position(startOffset)}
    override fun close(){closed()}
}
class Resolver(val file:File) {
    var modified:String?=null
    var reported:String?=null
    var declared=-1L
    var observed=-1L
    var offset=0L
    var available=true
    var opened=0
    var closed=0
    fun query(uri:Uri, columns:Array<String>, a:Any?,b:Any?,c:Any?) =
        Cursor(if(columns.single()==OpenableColumns.SIZE) reported else modified)
    fun openAssetFileDescriptor(uri:Uri,mode:String):Afd? =
        if(available) { opened++; Afd(file,declared,observed,offset){closed++} } else null
}
class Context(val contentResolver:Resolver)
data class StudioProject(val fingerprint:String,val track:Int)
private class Pipe(private val data:ByteArray,private val step:Int=997,private val failAfter:Int=-1):InputStream() {
    var used=0
    override fun read():Int {
        if(failAfter>=0 && used>=failAfter) throw IOException("simulated provider failure")
        return if(used==data.size) -1 else data[used++].toInt() and 255
    }
    override fun read(target:ByteArray,off:Int,len:Int):Int {
        if(failAfter>=0 && used>=failAfter) throw IOException("simulated provider failure")
        if(used==data.size) return -1
        val n=minOf(step,len,data.size-used,if(failAfter>=0)failAfter-used else Int.MAX_VALUE)
        data.copyInto(target,off,used,used+n);used+=n;return n
    }
    override fun markSupported()=false
}
private fun hash(b:ByteArray)=MessageDigest.getInstance("SHA-256").digest(b).joinToString(""){"%02x".format(it)}
fun main(args:Array<String>) {
    val dir=File(args.single()).apply{mkdirs()}
    val file=File(dir,"input.bin")
    val first=ByteArray(3*65536){((it*31+17)%251).toByte()}
    val changed=first.clone().also{it[95*1024]=(it[95*1024].toInt() xor 1).toByte()}
    val uri=Uri("content://synthetic/document/42")
    val resolver=Resolver(file)
    val store=HostStore(Context(resolver),File(dir,"audio").apply{mkdirs()})
    val limit=1024L*1024
    fun setup(bytes:ByteArray,modified:String?=null,reported:String?=bytes.size.toString(),
              declared:Long=-1,observed:Long=bytes.size.toLong(),offset:Long=0) {
        file.writeBytes(bytes);resolver.modified=modified;resolver.reported=reported;resolver.declared=declared;resolver.observed=observed;resolver.offset=offset
    }
    fun candidate(checkCancelled:()->Unit={},progress:(Long,Long?)->Unit={_,_->})=
        store.candidateFingerprint(uri,limit,checkCancelled,progress)
    fun strong(pipe:InputStream,extent:StudioMediaIdentity.Extent,cap:Long=limit,
               checkCancelled:()->Unit={},progress:(Long,Long?)->Unit={_,_->})=
        StudioMediaIdentity.full(uri.toString(),pipe,extent,cap,checkCancelled,progress)
    var pass=0;var fail=0
    fun case(name:String,run:()->Unit) {
        try{run();println("PASS $name");pass++}catch(e:Throwable){println("FAIL $name: "+e.message);fail++}
    }
    case("versioned strong identity covers changed middle for missing, zero, invalid and negative modification tags") {
        for(m in listOf(null,"0","unknown","-1")) {
            setup(first,m);val a=candidate()
            setup(changed,m);val b=candidate()
            check(a.kind==StudioMediaIdentity.Kind.STRONG_FULL && b.kind==a.kind)
            check(a.key!=b.key && a.contentBytes==first.size.toLong())
            check(a.key.endsWith(hash(first)) && b.key.endsWith(hash(changed)))
        }
    }
    case("unchanged content stable across unknown metadata variants") {
        setup(first,null);val a=candidate()
        setup(first,"0");val b=candidate()
        setup(first,"unknown",null,-1,-1);val c=candidate()
        check(a==b && b==c)
    }
    case("known positive metadata retains exact actual legacy fingerprint path") {
        setup(first,"1234567");val old=store.fingerprint(uri);val a=candidate()
        check(a.kind==StudioMediaIdentity.Kind.LEGACY_METADATA && a.key==old && a.contentBytes==null)
        setup(changed,"1234568");check(candidate().key!=old)
    }
    case("short exact digest remains versioned; legacy weak ID is not auto-associated") {
        setup(first.copyOf(4096));val old=store.fingerprint(uri);val a=candidate()
        check(a.key.endsWith(hash(first.copyOf(4096))) && a.key!=old && a.kind==StudioMediaIdentity.Kind.STRONG_FULL)
    }
    case("explicit slice hashes exactly offset plus length and excludes neighboring bytes") {
        val prefix=byteArrayOf(8,7,6);val suffix=byteArrayOf(1,2,3)
        val slice=first.copyOfRange(101,70101)
        setup(prefix+slice+suffix,reported=(prefix.size+slice.size+suffix.size).toString(),declared=slice.size.toLong(),
            observed=slice.size.toLong(),offset=prefix.size.toLong())
        val a=candidate()
        check(a.contentBytes==slice.size.toLong() && a.key.endsWith(hash(slice)))
        check(file.readBytes().contentEquals(prefix+slice+suffix))
    }
    case("nonseekable explicit slice reads no neighboring bytes") {
        val data=byteArrayOf(1,2,3,4,5,6);val pipe=Pipe(data,2)
        val a=strong(pipe,StudioMediaIdentity.Extent.Slice(4))
        check(pipe.used==4 && a.contentBytes==4L && a.key.endsWith(hash(data.copyOf(4))))
    }
    case("nonseekable unknown-length reaches EOF with monotonic progress") {
        val p=Pipe(first)
        val events=mutableListOf<Long>()
        val a=strong(p,StudioMediaIdentity.Extent.Unknown,progress={n,total->check(total==null);events+=n})
        check(p.used==first.size && a.contentBytes==first.size.toLong() && a.key.endsWith(hash(first)))
        check(events.last()==first.size.toLong() && events.zipWithNext().all{it.first<it.second})
    }
    case("unknown length cap fails closed without reading past cap") {
        val p=Pipe(first)
        check(runCatching{strong(p,StudioMediaIdentity.Extent.Unknown,10000)}.isFailure)
        check(p.used==10000)
    }
    case("declared slice truncated and whole claimed length truncated reject") {
        for(e in listOf(StudioMediaIdentity.Extent.Slice(1000),StudioMediaIdentity.Extent.Whole(1000))) {
            val p=Pipe(first.copyOf(999))
            check(runCatching{strong(p,e)}.isFailure)
            check(p.used==999)
        }
    }
    case("whole claimed length additionally rejects excess input") {
        val p=Pipe(first)
        check(runCatching{strong(p,StudioMediaIdentity.Extent.Whole(1000))}.isFailure)
        check(p.used==1001)
    }
    case("explicit empty slice exact; irrelevant suffix not read") {
        val p=Pipe(first)
        val a=strong(p,StudioMediaIdentity.Extent.Slice(0))
        check(a.contentBytes==0L && p.used==0 && a.key.endsWith(hash(byteArrayOf())))
    }
    case("inconsistent whole source lengths and unsafe unknown offset reject") {
        setup(first,reported="100",observed=first.size.toLong())
        check(runCatching{candidate()}.isFailure)
        setup(first,reported=null,observed=-1,offset=3)
        check(runCatching{candidate()}.isFailure)
    }
    case("provider read failure and non-progressing stream fail closed") {
        val p=Pipe(first,failAfter=2000)
        check(runCatching{strong(p,StudioMediaIdentity.Extent.Unknown)}.exceptionOrNull() is IOException)
        val stuck=object:InputStream(){override fun read()=0;override fun read(b:ByteArray,o:Int,l:Int)=0}
        check(runCatching{strong(stuck,StudioMediaIdentity.Extent.Unknown)}.isFailure)
    }
    case("cancellation before open and in read never returns identity; descriptor closes") {
        setup(first)
        val before=resolver.opened
        val stop=IllegalStateException("cancel")
        check(runCatching{candidate(checkCancelled={throw stop})}.exceptionOrNull()===stop)
        check(resolver.opened==before)
        var bytes=0L
        check(runCatching{candidate(checkCancelled={if(bytes>=65536)throw stop},progress={n,_->bytes=n})}.exceptionOrNull()===stop)
        check(bytes==65536L && resolver.opened==before+1 && resolver.opened==resolver.closed)
    }
    case("cancellation after final byte rejects identity rather than acknowledging completion") {
        val p=Pipe(first.copyOf(17))
        var end=false
        val stop=IllegalStateException("cancel after read")
        check(runCatching{strong(p,StudioMediaIdentity.Extent.Slice(17),checkCancelled={if(end)throw stop},progress={n,_->end=n==17L})}.exceptionOrNull()===stop)
        check(p.used==17)
    }
    case("missing provider descriptor fails closed and does not open legacy identity") {
        setup(first);resolver.available=false
        try{check(runCatching{candidate()}.isFailure)}finally{resolver.available=true}
    }
    case("legacy track, WAV, metadata and history path remain untouched; no identity alias") {
        setup(first,null);val old=store.fingerprint(uri);val oldId=projectId(old,0,"VIDEO")
        val oldWave=store.audioFile(StudioProject(old,0))
        val files=listOf(oldWave)+listOf(".json",".cues",".raw-ja.srt",".en.cues").map{File(dir,oldId+it)}
        files.forEachIndexed{i,f->f.writeBytes(byteArrayOf(8,i.toByte(),9))}
        val same=candidate()
        setup(changed,null);val newer=candidate()
        check(same.key!=old && newer.key!=old && same.key!=newer.key)
        for(k in listOf(same.key,newer.key)) {
            val id=projectId(k,0,"VIDEO")
            check(id!=oldId && !store.audioFile(StudioProject(k,0)).exists())
            check(listOf(".json",".cues",".raw-ja.srt",".en.cues").none{File(dir,id+it).exists()})
        }
        files.forEachIndexed{i,f->check(f.readBytes().contentEquals(byteArrayOf(8,i.toByte(),9)))}
    }
    check(resolver.opened==resolver.closed)
    println("RESULT passed=$pass failed=$fail total="+(pass+fail)+" descriptorsOpened="+resolver.opened+" descriptorsClosed="+resolver.closed)
    check(fail==0)
}
