package com.studiosubtitle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

/** Re-decode the exact third compacted window after measured seek 1904.
 * Independent raw one-shot actual model call, not the failed call's missing packet.
 */
object ActualNativeBoundaryDiagnostic {
 @JvmStatic fun main(args:Array<String>){
  require(args.size==2)
  val bytes=File(args[1]).readBytes()
  require(bytes.size==576000&&MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}=="826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd")
  val clip=FloatArray(144000);ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(clip)
  val original=FloatArray(656000)
  for(at in listOf(0,160000,320000,512000))clip.copyInto(original,at)
  val pcm=original.copyOfRange(304640,480000)+original.copyOfRange(512000,656000)
  check(pcm.size==1996*160)
  val g=StudioClassicBalancedNative.decodeVerified(File(args[0]),pcm)
  val times=g.ids.filter{it>=50364}.map{(it-50364)*2}
  println("RAW_DIAGNOSTIC frames=1996 generated="+g.ids.size+" text="+g.ids.count{it<50257}+
    " timestamps="+times+" outside="+times.filter{it>1996}+" reversed="+times.zipWithNext().filter{(a,b)->b<a})
  println("RAW_NO_SPEECH_PROB "+g.noSpeechProbability)
  val result=runCatching{StudioClassicCommittedAlignment.plan(g.ids,1996)}
  println("STRICT_PLAN_REJECTED "+result.isFailure+" message="+result.exceptionOrNull()?.message)
  val b=ByteBuffer.allocate(20+4*g.ids.size).order(ByteOrder.LITTLE_ENDIAN)
  b.putInt(0x314c5443).putInt(if(g.capped)1 else if(g.noSpeech)2 else 0).putInt(g.ids.size).putFloat(g.score).putFloat(g.noSpeechProbability)
  g.ids.forEach{b.putInt(it)}
  java.nio.file.Files.write(File("actual-boundary-raw.ctl1").toPath(),b.array(),java.nio.file.StandardOpenOption.CREATE_NEW)
 }
}
