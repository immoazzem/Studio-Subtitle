package com.studiosubtitle
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files

/** Host JNI lifecycle smoke. stub mode proves interface on deterministic fake CT2 only.
 * real mode exercises the real linked library with no model (negative controls).
 */
object StudioClassicPersistentJniSmoke {
 @JvmStatic fun main(args:Array<String>){
  check(args.size==1&&args[0] in listOf("stub","real"))
  check(StudioClassicCt2.available)
  val native=StudioClassicBalancedNative
  val ctrl=StudioClassicCt2.Control{}
  val controlType=StudioClassicCt2.Control::class.java
  fun m(name:String,vararg types:Class<*>)=native::class.java.getDeclaredMethod(name,*types).also{it.isAccessible=true}
  val open=m("nativeOpenCommittedSession",String::class.java,controlType)
  val decode=m("nativeDecodeCommittedSession",Long::class.javaPrimitiveType!!,FloatArray::class.java,controlType)
  val close=m("nativeCloseCommittedSession",Long::class.javaPrimitiveType!!)
  val oneShot=m("nativeDecodeCommitted",String::class.java,FloatArray::class.java,controlType)
  fun failed(f:()->Any?):Throwable {
   try{f()}catch(e:InvocationTargetException){return e.targetException}
   error("Native call unexpectedly succeeded")
  }
  val dir=Files.createTempDirectory("balanced-persistent-missing").toFile()
  val pcm=FloatArray(1280)
  try{
   check(failed{decode.invoke(native,0L,pcm,ctrl)}.message!!.contains("Stale"))
   check(failed{close.invoke(native,1L)}.message!!.contains("Stale"))
   check(failed{open.invoke(native,dir.absolutePath,StudioClassicCt2.Control{error("STOP")})}.message=="STOP")
   if(args[0]=="stub"){
    val id=open.invoke(native,dir.absolutePath,ctrl) as Long
    check(id>0)
    try {
     check(failed{open.invoke(native,dir.absolutePath,ctrl)}.message!!.contains("already open"))
     check(failed{oneShot.invoke(native,dir.absolutePath,pcm,ctrl)}.message!!.contains("already open"))
     val p=decode.invoke(native,id,pcm,ctrl) as ByteArray
     check(p.contentEquals(decode.invoke(native,id,pcm,ctrl) as ByteArray))
     val parsed=StudioClassicCommittedAlignment.parse(p,8)
     check(parsed.plan!!.text==listOf(10,11)&&parsed.path.last()==(2 to 3))
     check(failed{decode.invoke(native,id,FloatArray(15),ctrl)}.message!!.contains("PCM"))
     var reentry=false
     val resumed=decode.invoke(native,id,pcm,StudioClassicCt2.Control{
      if(!reentry){reentry=true;check(failed{close.invoke(native,id)}.message!!.contains("busy"))}
     }) as ByteArray
     check(reentry&&p.contentEquals(resumed))
     check(failed{decode.invoke(native,id,pcm,StudioClassicCt2.Control{error("STOP_WINDOW")})}.message=="STOP_WINDOW")
     check(p.contentEquals(decode.invoke(native,id,pcm,ctrl) as ByteArray))
    }finally{check(close.invoke(native,id)==true)}
    check(failed{decode.invoke(native,id,pcm,ctrl)}.message!!.contains("Stale"))
    val fresh=open.invoke(native,dir.absolutePath,ctrl) as Long
    try{check(fresh>id);check(failed{close.invoke(native,id)}.message!!.contains("Stale"))}
    finally{check(close.invoke(native,fresh)==true)}
    println("PERSISTENT_JNI_STUB_LIFECYCLE_PASS")
   }else{
    repeat(2){
     val e=failed{open.invoke(native,dir.absolutePath,ctrl)}
     check(e is IllegalStateException&&!e.message.orEmpty().contains("busy")&&!e.message.orEmpty().contains("already open"))
    }
    check(runCatching{native.withCommittedSessionVerified(dir){error("never")}}.exceptionOrNull() is IllegalArgumentException)
    println("PERSISTENT_JNI_REAL_NEGATIVE_PASS")
   }
  }finally{dir.delete()}
 }
}
