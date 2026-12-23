package com.studiosubtitle
import java.io.File
object SpeechMapCaptureDiagnostic {
 @JvmStatic fun main(args:Array<String>) {
  require(args.size==2)
  val bytes=File(args[1]).readBytes()
  check(java.security.MessageDigest.getInstance("SHA-256").digest(bytes).joinToString(""){"%02x".format(it.toInt() and 255)}==
   "cc4bc8b72674df1e8b3717b6c36c3e8c34b27d0e6fabae87ceca367a3173f731")
  val a=StudioClassicBalancedAlignment.parse(bytes,900)
  val raw=StudioClassicBalancedWords.mapVerifiedVocabulary(File(args[0]),a)
  val export=StudioClassicBalancedExport.render(raw,144000)
  check(export.cues.map{it.startMs to it.endMs}==listOf(1680L to 5360L,5360L to 8980L))
  // Synthetic mutation: remove only terminal timestamp, not genuine new inference.
  val tail=a.copy(generation=a.generation.copy(ids=a.generation.ids.dropLast(1)))
  val retry=StudioClassicSeek.advance(0,900,tail.generation.ids,false)
  check(retry.retryTail && retry.nextFrame==500L && retry.segments.flatMap{it.tokens}.count{it<50257}==25)
  check(runCatching{StudioClassicBalancedAllocation.allocate(raw.words,retry.segments)}.exceptionOrNull() is IllegalArgumentException)
  check(runCatching{StudioClassicBalancedExport.render(raw.copy(raw=tail),144000)}.exceptionOrNull() is IllegalArgumentException)
  System.err.println("SYNTHETIC_TAIL retry=500 accepted=25 full=44 rejected_by_allocation_and_export")
  val words=export.smoothing!!.segments.flatMap{it.words}
  val w=words.first{it.endSeconds-it.startSeconds>=0.08}
  val cut=((w.startSeconds+w.endSeconds)/2*16000).toLong()
  check(cut in 1 until 144000L)
  val layouts=listOf(85760L,cut)
  val gap=48000L; val lead=32000L
  for(split in layouts) {
   val spans=listOf(StudioClassicSpeechMap.Span(lead,lead+split),
      StudioClassicSpeechMap.Span(lead+split+gap,lead+144000+gap))
   val m=StudioClassicSpeechMap(spans,256000)
   check(m.originalSample(split,true)==lead+split)
   check(m.originalSample(split,false)==lead+split+gap)
   check(m.upstreamWordSeconds(0.0,0.0)==(2.0 to 2.0))
   for((badStart,badEnd) in listOf(-0.1 to 1.0, 1.0 to 0.5, Double.NaN to 0.5, 1.0 to Double.POSITIVE_INFINITY, 0.0 to 9.01)) {
    check(runCatching{m.upstreamWordSeconds(badStart,badEnd)}.exceptionOrNull() is IllegalArgumentException)
   }
   println("LAYOUT $split $lead $gap")
   for((segI,seg) in export.smoothing.segments.withIndex()) {
    for((i,word) in seg.words.withIndex()) {
     val s=word.startSeconds;val e=word.endSeconds
     val pair=m.upstreamWordSeconds(s,e)
     println("WORD $segI $i $s $e ${pair.first} ${pair.second}")
    }
   }
  }
 }
}
