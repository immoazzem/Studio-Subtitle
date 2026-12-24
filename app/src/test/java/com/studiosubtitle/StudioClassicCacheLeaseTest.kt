package com.studiosubtitle

import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test

class StudioClassicCacheLeaseTest {
 private val bytes="known pinned toy model".toByteArray()
 private val digest=MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}
 private fun spec(name:String)=StudioClassicPreviewAssets.BundleSpec(name,"toy",listOf(StudioClassicPreviewAssets.DownloadAsset("model.bin",bytes.size.toLong(),digest,"unused")))
 private fun prepare(base:File, s:StudioClassicPreviewAssets.BundleSpec, check:()->Unit={}):File=
  StudioClassicPreviewAssets.prepareBundle(base,s,check,{}, {_,consume->bytes.inputStream().use(consume)})
 @Test fun corruptRepairCannotReplaceAnActiveDirectory(){
  val base=Files.createTempDirectory("lease-repair").toFile()
  try{
   val s=spec("toy");val dir=prepare(base,s);val path=File(dir,"model.bin")
   StudioClassicCacheLease.read(dir){
    path.writeText("corrupt") // simulate external fault; lease prevents coordinated repair
    assertThrows(IllegalStateException::class.java){prepare(base,s)}
    assertEquals("corrupt",path.readText())
    assertFalse(dir.parentFile.list()!!.any{it.startsWith(".partial-")})
   }
   val repaired=prepare(base,s)
   assertArrayEquals(bytes,File(repaired,"model.bin").readBytes())
  }finally{base.deleteRecursively()}
 }
 @Test fun validCacheMayBeReusedAndSiblingRepairAllowed(){
  val base=Files.createTempDirectory("lease-sibling").toFile()
  try{
   val a=prepare(base,spec("a"));val b=prepare(base,spec("b"))
   StudioClassicCacheLease.read(a){
    assertEquals(a,prepare(base,spec("a")))
    File(b,"model.bin").writeText("corrupt")
    assertArrayEquals(bytes,File(prepare(base,spec("b")),"model.bin").readBytes())
   }
  }finally{base.deleteRecursively()}
 }
 @Test fun concurrentReadAndMutationAreExclusiveEvenAcrossThreads(){
  val base=Files.createTempDirectory("lease-threads").toFile()
  try{
   val ready=CountDownLatch(1);val release=CountDownLatch(1);val err=AtomicReference<Throwable?>()
   val t=Thread{try{StudioClassicCacheLease.read(base){ready.countDown();release.await()}}catch(x:Throwable){err.set(x);ready.countDown()}}
   t.start();ready.await()
   try{
    assertNull(err.get())
    assertThrows(IllegalStateException::class.java){StudioClassicCacheLease.mutate(base){error("not entered")}}
    StudioClassicCacheLease.read(base){assertTrue(true)}
   }finally{release.countDown();t.join()}
   assertNull(err.get())
   StudioClassicCacheLease.mutate(base){
    assertThrows(IllegalStateException::class.java){StudioClassicCacheLease.read(base){error("not entered")}}
    assertThrows(IllegalStateException::class.java){StudioClassicCacheLease.mutate(base){error("not entered")}}
   }
  }finally{base.deleteRecursively()}
 }
 @Test fun cancellationAndExceptionReleaseReservation(){
  val base=Files.createTempDirectory("lease-cancel").toFile()
  try{
   var n=0
   assertEquals("STOP",assertThrows(IllegalStateException::class.java){
    StudioClassicCacheLease.read(base,{if(++n==2)error("STOP")}){error("not entered")}
   }.message)
   StudioClassicCacheLease.mutate(base){assertTrue(true)}
   assertThrows(IllegalArgumentException::class.java){StudioClassicCacheLease.mutate(base){throw IllegalArgumentException("failure")}}
   StudioClassicCacheLease.read(base){assertTrue(true)}
  }finally{base.deleteRecursively()}
 }
 @Test fun finalPublisherMustRecheckLeaseAfterStage(){
  val base=Files.createTempDirectory("lease-final-publish").toFile()
  try{
   val s=spec("toy");val dir=prepare(base,s);val path=File(dir,"model.bin")
   path.writeText("corrupt")
   val inputStarted=CountDownLatch(1);val allowInput=CountDownLatch(1);val failure=AtomicReference<Throwable?>()
   val thread=Thread{
    try{StudioClassicPreviewAssets.prepareBundle(base,s,{}, {},{_,consume->
       inputStarted.countDown()
       check(allowInput.await(10,java.util.concurrent.TimeUnit.SECONDS))
       bytes.inputStream().use(consume)
    })}
    catch(t:Throwable){failure.set(t);inputStarted.countDown()}
   }
   thread.start()
   try{
    assertTrue(inputStarted.await(10,java.util.concurrent.TimeUnit.SECONDS))
    StudioClassicCacheLease.read(dir){
       allowInput.countDown();thread.join(10000);assertFalse(thread.isAlive)
       assertTrue(failure.get() is IllegalStateException)
       assertEquals("corrupt",path.readText())
       assertFalse(dir.parentFile.list()!!.any{it.startsWith(".partial-")})
    }
   }finally{allowInput.countDown();thread.join(10000)}
   assertArrayEquals(bytes,File(prepare(base,s),"model.bin").readBytes())
  }finally{base.deleteRecursively()}
 }
 @Test fun failedNativeManifestReleasesReader(){
  val base=Files.createTempDirectory("lease-native-failed").toFile()
  try{
   assertThrows(IllegalArgumentException::class.java){
     StudioClassicBalancedNative.decodeVerifiedWith(base,FloatArray(16),{}){_,_,_->error("must not enter native")}
   }
   StudioClassicCacheLease.mutate(base){assertTrue(true)}
  }finally{base.deleteRecursively()}
 }
 @Test fun parentAliasCannotBypassLease(){
  val base=Files.createTempDirectory("lease-alias").toFile()
  try{
   val real=File(base,"real").apply{mkdir()};val alias=File(base,"alias")
   Files.createSymbolicLink(alias.toPath(),real.toPath())
   val a=File(real,"model");val b=File(alias,"model")
   StudioClassicCacheLease.read(a){
    assertThrows(IllegalStateException::class.java){StudioClassicCacheLease.mutate(b){error("must not enter")}}
   }
   StudioClassicCacheLease.mutate(b){assertTrue(true)}
   Files.delete(alias.toPath())
  }finally{base.deleteRecursively()}
 }
}
