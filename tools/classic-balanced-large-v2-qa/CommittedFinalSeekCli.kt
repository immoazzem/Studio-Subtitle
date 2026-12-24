package com.studiosubtitle
object CommittedFinalSeekCli {
 @JvmStatic fun main(args:Array<String>){
  generateSequence(::readLine).forEach { line ->
   val v=line.trim().split(Regex("\\s+"))
   require(v.size==5)
   try{println(StudioClassicCommittedTiming.finalSeek(v[0].toLong(),v[1].toInt(),v[2].toInt(),v[3]=="1",v[4].toDouble()))}
   catch(e:IllegalArgumentException){println("REJECT")}
  }
 }
}
