package com.studiosubtitle

import java.io.File
import org.junit.Assert.*
import org.junit.Test

class StudioClassicBalancedMultiTrialTest {
 private fun span(a:Long,b:Long)=StudioClassicSpeechMap.Span(a,b)
 private fun source(at:Long,n:Int)=FloatArray(n)
 private fun fixture(frames:Int,ids:List<Int>,words:Map<Int,String>,ends:List<Int>):StudioClassicBalancedWords.CommittedResult {
    val plan=StudioClassicCommittedAlignment.plan(ids,frames)
    assertEquals(plan.text.size,ends.size)
    val path=mutableListOf<Pair<Int,Int>>();var row=0;var col=0
    path+=0 to 0
    for(end in ends){
        while(col<end){col++;path+=row to col}
        row++;path+=row to col
    }
    while(col<frames/2-1){col++;path+=row to col}
    val raw=StudioClassicCommittedAlignment.Result(StudioClassicLongTrial.Packet(ids,-.1f,.2f,false,false),
      frames,plan,List(plan.text.size){.8f},if(plan.text.isEmpty())emptyList()else path)
    return StudioClassicBalancedWords.CommittedResult(raw,StudioClassicBalancedWords.mapCommitted(raw){words.getValue(it).toByteArray()})
 }
 private fun terminal(frames:Int,id:Int=11,text:String="日")=fixture(frames,listOf(50364,id,50364+frames/2),mapOf(id to text),listOf(minOf(40,frames/2-1)))
 private fun partial(pending:List<Int> = listOf(22))=fixture(3000,listOf(50364,11,50414,50414)+pending,mapOf(11 to "日"),listOf(40))
 private fun real():StudioClassicBalancedWords.CommittedResult {
    val raw=StudioClassicCommittedAlignment.parse(File("actual-terminal.cta2").readBytes(),900)
    return StudioClassicBalancedWords.mapCommittedVerifiedVocabulary(File("../studio-long-qa/model"),raw)
 }
 @Test fun twoWindowsWithRealSecondCaptureRestoreOriginalTimeline(){
    val sizes=mutableListOf<Int>();val progress=mutableListOf<Long>();val reads=mutableListOf<Pair<Long,Int>>()
    val total=656000L
    val r=StudioClassicBalancedMultiTrial.run(total,listOf(span(0,480000),span(512000,656000)),{at,n->reads+=at to n;source(at,n)},
      {pcm->sizes+=pcm.size;if(sizes.size==1)terminal(3000)else real()},progress={at,_->progress+=at})
    assertEquals(StudioClassicBalancedMultiTrial.Status.COMPLETE,r.status)
    assertEquals(listOf(0L to 480000,512000L to 144000),reads);assertEquals(listOf(480000,144000),sizes);assertEquals(listOf(3000L,3900L),progress)
    assertEquals(2,r.windows);assertEquals(45,r.committedTokens)
    assertEquals(3,r.cues.size)
    assertEquals(listOf(33680L to 37360L,37360L to 40980L),r.cues.drop(1).map{it.startMs to it.endMs})
    assertEquals(Subtitle.srt(r.cues,true),r.srt)
 }
 @Test fun pendingRecoveryUsesMeasuredRewindNotTentative(){
    val windows=mutableListOf<Int>();val progress=mutableListOf<Long>();val reads=mutableListOf<Pair<Long,Int>>()
    val r=StudioClassicBalancedMultiTrial.run(480000,listOf(span(0,480000)),{at,n->reads+=at to n;source(at,n)},
      {pcm->windows+=pcm.size;if(windows.size==1)partial()else terminal(2920,22,"本")},progress={at,_->progress+=at})
    assertEquals(StudioClassicBalancedMultiTrial.Status.COMPLETE,r.status)
    assertEquals(listOf(0L to 480000,12800L to 467200),reads);assertEquals(listOf(480000,467200),windows);assertEquals(listOf(80L,3000L),progress)
    assertEquals("日本",r.cues.joinToString(""){it.text});assertEquals(2,r.committedTokens)
    assertTrue(r.cues[0].endMs<=r.cues[1].startMs)
 }
 @Test fun pendingMismatchAndNotFullyCommittedDoNotPublishPartialSrt(){
    val cases=listOf(terminal(2920,33,"他"),fixture(2920,listOf(50364,22,50414,50414,23),mapOf(22 to "本"),listOf(40)))
    for((i,second) in cases.withIndex()){
      var calls=0
      val pending=if(i==0)listOf(22)else listOf(22,23)
      val r=StudioClassicBalancedMultiTrial.run(480000,listOf(span(0,480000)),::source,{_->if(++calls==1)partial(pending)else second})
      assertEquals(StudioClassicBalancedMultiTrial.Status.INCOMPLETE,r.status)
      assertEquals(2,r.windows);assertTrue(r.cues.isEmpty());assertEquals("",r.srt);assertEquals(1,r.committedTokens)
    }
 }
 @Test fun noSpeechMapAndUnalignedOrOneFrameNeverClaimComplete(){
    val absent=StudioClassicBalancedMultiTrial.run(1000,emptyList(),::source,{error("no decode")})
    assertEquals(StudioClassicBalancedMultiTrial.Status.NO_MAPPED_SPEECH,absent.status);assertEquals("",absent.srt)
    for(n in listOf(321L,160L)){
       val r=StudioClassicBalancedMultiTrial.run(n,listOf(span(0,n)),::source,{error("no decode")})
       assertEquals(StudioClassicBalancedMultiTrial.Status.INCOMPLETE,r.status)
    }
    val r=StudioClassicBalancedMultiTrial.run(480160,listOf(span(0,480160)),::source,{terminal(3000)})
    assertEquals(StudioClassicBalancedMultiTrial.Status.INCOMPLETE,r.status);assertTrue(r.cues.isEmpty());assertEquals("",r.srt)
 }
 @Test fun emptyCapAndPendingOnlyFailClosed(){
    for((name,n) in listOf("empty" to 8,"pending-only" to 8,"capped" to 201)){
       val raw=StudioClassicCommittedAlignment.parse(File(name+".cta2").readBytes(),n)
       val words=StudioClassicBalancedWords.mapCommittedVerifiedVocabulary(File("missing"),raw)
       val r=StudioClassicBalancedMultiTrial.run(n*160L,listOf(span(0,n*160L)),::source,{words})
       assertEquals(StudioClassicBalancedMultiTrial.Status.INCOMPLETE,r.status);assertEquals("",r.srt)
    }
 }
 @Test fun realGapInsideWordUsesMidpointNotIndependentEndpoints(){
    val cut=29439L;val lead=32000L;val gap=48000L
    val r=StudioClassicBalancedMultiTrial.run(256000,listOf(span(lead,lead+cut),span(lead+cut+gap,lead+144000+gap)),::source,{real()})
    assertEquals(StudioClassicBalancedMultiTrial.Status.COMPLETE,r.status)
    assertEquals(6680L,r.cues.first().startMs)
    assertEquals(10360L,r.cues.first().endMs)
    assertEquals(13980L,r.cues.last().endMs)
 }
 @Test fun malformedExtentAndUnserializableTextNeverReturnSuccess() {
    assertThrows(IllegalArgumentException::class.java){
      StudioClassicBalancedMultiTrial.run(1280,listOf(span(0,1280)),::source,{terminal(10)})
    }
    assertThrows(IllegalArgumentException::class.java){
      StudioClassicBalancedMultiTrial.run(1280,listOf(span(0,1280)),::source,{terminal(8,11,"\r日")})
    }
 }
 @Test fun decodedMoreThanOneWindowIsNotReleasedOnLaterCancellation() {
    var calls=0
    assertEquals("STOP_LATE",assertThrows(IllegalStateException::class.java) {
      StudioClassicBalancedMultiTrial.run(624000,listOf(span(0,624000)),::source,
        { if(++calls==1)terminal(3000) else error("STOP_LATE") })
    }.message)
    assertEquals(2,calls)
 }
 @Test fun malformedSourceAndCancellationStopWithoutResult(){
    assertThrows(IllegalStateException::class.java){StudioClassicBalancedMultiTrial.run(1280,listOf(span(0,1280)),{_,n->FloatArray(n-1)},{error("never")})}
    assertThrows(IllegalArgumentException::class.java){StudioClassicBalancedMultiTrial.run(1280,listOf(span(0,1280)),{_,n->FloatArray(n){Float.NaN}},{error("never")})}
    assertEquals("STOP",assertThrows(IllegalStateException::class.java){
      StudioClassicBalancedMultiTrial.run(1280,listOf(span(0,1280)),::source,{error("never")},checkCancelled={error("STOP")})
    }.message)
 }
}
