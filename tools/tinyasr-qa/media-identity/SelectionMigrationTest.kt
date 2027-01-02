package com.studiosubtitle
import java.io.File
import java.util.concurrent.CancellationException
private val uri="content://synthetic/document/42"
private val hex="a".repeat(64)
private fun weak(mod:String="null")="$uri|196608|$mod|$hex"
private fun strong(c:Char='b')="studio-media-v2:sha256-full|"+uri.length+":"+uri+"|196608|"+c.toString().repeat(64)
private fun record(key:String,track:Int=0,mode:String="VIDEO",u:String=uri)=
 StudioMediaSelection.Ref(StudioMediaSelection.id(key,track,mode),u,track,mode,key)
private fun result(key:String,kind:StudioMediaIdentity.Kind=StudioMediaIdentity.Kind.STRONG_FULL)=
 StudioMediaIdentity.Result(key,kind,if(kind==StudioMediaIdentity.Kind.STRONG_FULL)196608L else null)
fun main(args:Array<String>){
 val root=File(args.single()).apply{mkdirs()}
 val old=record(weak())
 val originals=listOf(".json",".cues",".raw-ja.srt",".en.cues",".wav").mapIndexed{i,s->File(root,old.id+s).apply{writeBytes(byteArrayOf(9,i.toByte(),7))}}
 val rows=mutableListOf(old)
 var writes=0
 fun select(r:StudioMediaIdentity.Result,known:List<StudioMediaSelection.Ref> = rows,check:()->Unit={}):StudioMediaSelection.Selection =
  StudioMediaSelection.select(uri,0,"VIDEO",r,known,check){ref->writes++;rows.removeAll{it.id==ref.id};rows.add(ref);File(root,ref.id+".json").writeText(ref.key)}
 fun access(ref:StudioMediaSelection.Ref,read:(StudioMediaIdentity.Kind)->StudioMediaIdentity.Result)=StudioMediaSelection.history(ref,{},read)
 var pass=0;var fail=0
 fun test(name:String,f:()->Unit){try{f();println("PASS $name");pass++}catch(e:Throwable){println("FAIL $name: "+e.message);fail++}}
 test("weak histories with missing/zero/invalid/negative metadata are never trusted") {
  for(m in listOf("null","0","bad","-1"))check(StudioMediaSelection.kind(uri,weak(m))==null)
  check(StudioMediaSelection.kind(uri,weak("123"))==StudioMediaIdentity.Kind.LEGACY_METADATA)
  check(StudioMediaSelection.kind(uri,strong())==StudioMediaIdentity.Kind.STRONG_FULL)
  check(StudioMediaSelection.kind(uri,strong().dropLast(1))==null)
 }
 var selected:StudioMediaSelection.Selection?=null
 test("strong reselect writes a distinct id and warns while keeping weak history") {
  selected=select(result(strong()))
  val x=selected!!
  check(x.ref.id!=old.id && x.warning!=null && x.warning.contains("Older project"))
  check(rows.any{it==old} && rows.any{it==x.ref})
  check(File(root,x.ref.id+".json").isFile && !File(root,x.ref.id+".cues").exists())
 }
 test("same strong input reuses only its own project and not old weak cues") {
  val x=select(result(strong()));check(x.ref==selected!!.ref)
  check(rows.count{it.id==x.ref.id}==1)
  check(!StudioMediaSelection.hasReusableCues(x.ref,{}, {id->id==old.id}))
  check(StudioMediaSelection.hasReusableCues(x.ref,{}, {id->id==x.ref.id}))
 }
 test("changed strong input forks separate record; old tracks and WAV unchanged") {
  val x=select(result(strong('c')))
  check(x.ref.id!=old.id && x.ref.id!=selected!!.ref.id)
  originals.forEachIndexed{i,f->check(f.readBytes().contentEquals(byteArrayOf(9,i.toByte(),7)))}
 }
 test("legacy positive metadata id is unchanged and trusted candidate kind required") {
  val key=weak("123")
  val x=select(result(key,StudioMediaIdentity.Kind.LEGACY_METADATA))
  check(x.ref.id==record(key).id)
  val before=writes;check(runCatching{select(result(weak(),StudioMediaIdentity.Kind.LEGACY_METADATA))}.isFailure);check(writes==before)
 }
 test("cancellation barrier prevents metadata writes and cue lookup") {
  val stop=CancellationException("cancel");val before=writes
  check(runCatching{select(result(strong('d')),check={throw stop})}.exceptionOrNull()===stop)
  var looked=false
  check(runCatching{StudioMediaSelection.hasReusableCues(selected!!.ref,{throw stop}){looked=true;true}}.exceptionOrNull()===stop)
  check(!looked && writes==before)
 }
 test("cancel after cue lookup does not acknowledge skip") {
  val stop=CancellationException("cancel");var looked=false
  check(runCatching{StudioMediaSelection.hasReusableCues(selected!!.ref,{if(looked)throw stop}){looked=true;true}}.exceptionOrNull()===stop)
 }
 test("weak archive history never reopens provider or associates live media; saved routes unchanged") {
  var opened=false
  val x=access(old){opened=true;error("must not open")}
  check(!x.liveAllowed && x.warning!!.contains("playback") && !opened)
  originals.forEachIndexed{i,f->check(f.readBytes().contentEquals(byteArrayOf(9,i.toByte(),7)))}
 }
 test("strong history explicitly requests full verification even when provider now reports a date") {
  val ref=record(strong())
  var kind:StudioMediaIdentity.Kind?=null
  val a=access(ref){kind=it;result(strong())}
  check(kind==StudioMediaIdentity.Kind.STRONG_FULL && a.liveAllowed && a.warning==null)
  val b=access(ref){result(weak("123"),StudioMediaIdentity.Kind.LEGACY_METADATA)}
  check(!b.liveAllowed)
 }
 test("strong or positive history mismatch or missing provider becomes exportable archive") {
  for(ref in listOf(record(strong()),record(weak("123")))){
   val a=access(ref){result(strong('c'))};check(!a.liveAllowed)
   val b=access(ref){throw java.io.IOException("provider unavailable")};check(!b.liveAllowed && b.warning!!.contains("saved"))
  }
 }
 test("history cooperatively propagates cancellation and does not permit playback") {
  val stop=CancellationException("stop")
  check(runCatching{access(record(strong())){throw stop}}.exceptionOrNull()===stop)
  var read=false
  check(runCatching{StudioMediaSelection.history(record(strong()),{if(read)throw stop}){read=true;result(strong())}}.exceptionOrNull()===stop)
 }
 test("foreign id collision is rejected without a write") {
  val target=record(strong('e'));val conflict=target.copy(key=weak())
  val before=writes;check(runCatching{select(result(strong('e')),listOf(conflict))}.isFailure);check(writes==before)
 }
 test("long progress uses bounded percent and unknown length remains indeterminate") {
  val known=StudioMediaSelection.progress(65536*32L,65536*64L)
  check(known.label.contains("2 MiB") && known.fraction==0.5f)
  check(StudioMediaSelection.progress(65536L,null).fraction==null)
  check(StudioMediaSelection.progress(20,10).fraction==1f)
 }
 println("RESULT passed=$pass failed=$fail total="+(pass+fail)+" writes=$writes")
 check(fail==0)
}
