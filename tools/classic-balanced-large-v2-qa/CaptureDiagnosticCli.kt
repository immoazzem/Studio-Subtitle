package com.studiosubtitle
import java.io.File
object CaptureDiagnosticCli {
 @JvmStatic fun main(args:Array<String>) {
  val sampleCount=args[2].toInt();val n=sampleCount/160
  val a=StudioClassicBalancedAlignment.parse(File(args[1]).readBytes(),n)
  val raw=StudioClassicBalancedWords.mapVerifiedVocabulary(File(args[0]),a)
  println("GEN tokens="+a.generation.ids.size+" text="+raw.words.flatMap{it.ids}.size+" path="+a.path.size+" start/end="+a.path.firstOrNull()+"/"+a.path.lastOrNull())
  println("TIMESTAMP_MILLIS "+a.generation.ids.filter{it>=50364}.map{(it-50364)*20})
  val step=StudioClassicSeek.advance(0,n.toLong(),a.generation.ids,false)
  println("SEEK next="+step.nextFrame+" retry="+step.retryTail+" segments="+step.segments.map{Triple(it.startFrame,it.endFrame,it.timing)})
  val alloc=StudioClassicBalancedAllocation.allocate(raw.words,step.segments)
  println("ALLOCATION "+alloc.segments.map{listOf(it.requestedStart,it.requestedEnd,it.consumedStart,it.consumedEnd,it.tokenDelta)})
  val s=StudioClassicBalancedSmoothing.smooth(alloc,0,0.0)
  println("SMOOTH median="+alloc.medianDurationSeconds+" max="+alloc.maxDurationSeconds+" last="+s.lastSpeechTimestamp)
  s.segments.forEachIndexed{i,v->
   println("SEG "+i+" "+v.startSeconds+" "+v.endSeconds+" wordCount="+v.words.size+" crossed="+v.allocation.crossedBoundary)
   var end=v.startSeconds
   v.words.forEachIndexed{j,w->
    if(w.startSeconds<end||w.endSeconds<w.startSeconds||w.endSeconds>v.endSeconds)
      println("BAD_WORD "+j+" priorEnd="+end+" start="+w.startSeconds+" end="+w.endSeconds+" cueEnd="+v.endSeconds)
    end=w.endSeconds
   }
  }
 }
}
