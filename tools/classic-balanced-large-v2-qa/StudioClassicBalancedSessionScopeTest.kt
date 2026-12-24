package com.studiosubtitle
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import org.junit.Assert.*
import org.junit.Test

class StudioClassicBalancedSessionScopeTest {
 private val packet get()=File("partial.cta2").readBytes()
 private class Fake {
  var opened=0;var closed=0;var decoded=0
  var active=false;var closeFailure=false
  fun open():Long{check(!active);active=true;opened++;return 123}
  fun close(id:Long){check(active&&id==123L);active=false;closed++;if(closeFailure)error("CLOSE")}
 }
 @Test fun twoWindowsOpenAndCloseOnceEscapeInvalid(){
  val f=Fake(); lateinit var escaped:StudioClassicBalancedSessionScope.Session
  val words=StudioClassicBalancedSessionScope.use(f::open,{id,pcm,_->
   assertEquals(123,id);assertEquals(32160,pcm.size);f.decoded++;packet
  },f::close,{"日".toByteArray()},{}) { s->
   escaped=s
   val r=s.decode(FloatArray(32160));assertEquals(r,s.decode(FloatArray(32160)));r.words
  }
  assertEquals(listOf(11),words.flatMap{it.ids});assertEquals(1,f.opened);assertEquals(1,f.closed);assertEquals(2,f.decoded)
  assertThrows(IllegalStateException::class.java){escaped.decode(FloatArray(32160))}
 }
 @Test fun cancellationAfterOpenStillClosesAndSuppressesCleanupFailure(){
  val f=Fake();f.closeFailure=true;var checks=0
  val e=assertThrows(IllegalStateException::class.java){
   StudioClassicBalancedSessionScope.use(f::open,{_,_,_->error("never")},f::close,{"x".toByteArray()},
    {if(++checks==2)error("STOP")}) {error("never")}
  }
  assertEquals("STOP",e.message);assertEquals("CLOSE",e.suppressed.single().message);assertEquals(1,f.closed)
 }
 @Test fun decodeFailureAndUserBlockFailureClose(){
  val f=Fake()
  val e=assertThrows(IllegalArgumentException::class.java){
   StudioClassicBalancedSessionScope.use(f::open,{_,_,_->byteArrayOf(0)},f::close,{"x".toByteArray()},{}){s->s.decode(FloatArray(32160))}
  }
  assertNotNull(e);assertEquals(1,f.closed)
 }
 @Test fun reentryCrossThreadAndBadPcmRejectBeforeTransport(){
  val f=Fake();lateinit var live:StudioClassicBalancedSessionScope.Session;var reentered=false
  StudioClassicBalancedSessionScope.use(f::open,{_,_,_->
   f.decoded++
   reentered=runCatching{live.decode(FloatArray(32160))}.exceptionOrNull() is IllegalStateException
   packet
  },f::close,{"日".toByteArray()},{}) { s->
   live=s; val other=AtomicReference<Throwable?>()
   val t=Thread{other.set(runCatching{s.decode(FloatArray(32160))}.exceptionOrNull())};t.start();t.join()
   assertTrue(other.get() is IllegalStateException)
   assertThrows(IllegalArgumentException::class.java){s.decode(FloatArray(15))}
   assertThrows(IllegalArgumentException::class.java){s.decode(FloatArray(32160){Float.NaN})}
   assertEquals(0,f.decoded)
   s.decode(FloatArray(32160));assertTrue(reentered)
  }
  assertEquals(1,f.decoded);assertEquals(1,f.closed)
 }
 @Test fun failedOpenNeverClosesUnknownHandle(){
  val f=Fake()
  assertThrows(IllegalStateException::class.java){StudioClassicBalancedSessionScope.use({error("OPEN")},{_,_,_->packet},f::close,{"x".toByteArray()},{}){error("never")}}
  assertEquals(0,f.closed)
 }
}
