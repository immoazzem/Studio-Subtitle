package com.studiosubtitle
import java.io.File
import java.lang.reflect.InvocationTargetException
import java.nio.file.Files

/** Host JNI negative controls only: requires a genuine linked CT2 library, no weights. */
object StudioClassicCommittedJniSmoke {
 @JvmStatic fun main(args:Array<String>){
  check(StudioClassicCt2.available){"CT2 JNI library not loaded"}
  val dir=Files.createTempDirectory("committed-jni-missing").toFile()
  try{
   val method=StudioClassicBalancedNative::class.java.getDeclaredMethod("nativeDecodeCommitted",String::class.java,FloatArray::class.java,StudioClassicCt2.Control::class.java)
   method.isAccessible=true
   fun failure(pcm:FloatArray,check:StudioClassicCt2.Control):Throwable {
    try{method.invoke(StudioClassicBalancedNative,dir.absolutePath,pcm,check)}catch(e:InvocationTargetException){return e.targetException}
    error("Native call unexpectedly succeeded.")
   }
   check(failure(FloatArray(15),StudioClassicCt2.Control{}).message!!.contains("Invalid Classic Balanced PCM window"))
   check(failure(FloatArray(16),StudioClassicCt2.Control{throw IllegalStateException("QA_CANCEL")}).message=="QA_CANCEL")
   repeat(2){
    val e=failure(FloatArray(320),StudioClassicCt2.Control{})
    check(e is IllegalStateException && !e.message.orEmpty().contains("busy"))
   }
   check(runCatching{StudioClassicBalancedNative.decodeCommittedVerified(dir,FloatArray(320))}.exceptionOrNull() is IllegalArgumentException)
   check(runCatching{StudioClassicBalancedNative.decodeCommittedVerified(dir,FloatArray(320){Float.NaN})}.exceptionOrNull() is IllegalArgumentException)
   println("CTA2_JNI_NEGATIVE_CONTROLS_PASS 6")
  }finally{dir.delete()}
 }
}
