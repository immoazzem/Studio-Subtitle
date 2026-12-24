package com.studiosubtitle
import java.io.File
object MultiTrialReplayCli {
 @JvmStatic fun main(args:Array<String>){
  require(args.size==1)
  val decoded=StudioClassicCommittedAlignment.parse(File("actual-terminal.cta2").readBytes(),900)
  val words=StudioClassicBalancedWords.mapCommittedVerifiedVocabulary(File(args[0]),decoded)
  fun span(a:Long,b:Long)=StudioClassicSpeechMap.Span(a,b)
  val cut=29439L;val lead=32000L;val gap=48000L
  val g=StudioClassicBalancedMultiTrial.run(256000,listOf(span(lead,lead+cut),span(lead+cut+gap,lead+144000+gap)),{_,n->FloatArray(n)},{words})
  check(g.status==StudioClassicBalancedMultiTrial.Status.COMPLETE)
  File("multi-gap.srt").writeText(g.srt)
  val ids=listOf(50364,11,51864);val plan=StudioClassicCommittedAlignment.plan(ids,3000)
  val raw=StudioClassicCommittedAlignment.Result(StudioClassicLongTrial.Packet(ids,-.1f,.2f,false,false),3000,plan,listOf(.8f),
   (0..40).map{0 to it}+(40..1499).map{1 to it})
  val first=StudioClassicBalancedWords.CommittedResult(raw,StudioClassicBalancedWords.mapCommitted(raw){"日".toByteArray()})
  var calls=0
  val r=StudioClassicBalancedMultiTrial.run(656000,listOf(span(0,480000),span(512000,656000)),{_,n->FloatArray(n)},{if(++calls==1)first else words})
  check(r.status==StudioClassicBalancedMultiTrial.Status.COMPLETE)
  File("multi-two.srt").writeText(r.srt)
  println("MULTI_REPLAY_COMPLETE windows="+r.windows+" cues="+r.cues.size+" tokens="+r.committedTokens)
 }
}
