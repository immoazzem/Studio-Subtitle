package com.studiosubtitle
object CommittedPlanCli {
 @JvmStatic fun main(args:Array<String>){
  generateSequence(::readLine).forEach { line ->
   val v=line.trim().split(Regex("\\s+")).map{it.toInt()}
   require(v.size>=2&&v.size==v[1]+2)
   try {
    val p=StudioClassicCommittedAlignment.plan(v.drop(2),v[0])
    println((listOf(p.nextFrame,if(p.terminal)1 else 0,p.text.size)+p.text+listOf(p.pending.size)+p.pending).joinToString(" "))
   } catch(e:RuntimeException){println("REJECT")}
  }
 }
}
