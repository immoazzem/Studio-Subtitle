package com.studiosubtitle
import java.util.Base64
private fun dec(s: String)=Base64.getDecoder().decode(s).toString(Charsets.UTF_8)
private fun enc(s: String)=Base64.getEncoder().encodeToString(s.toByteArray(Charsets.UTF_8))
fun main(){
    val r=System.`in`.bufferedReader()
    val phrases=List(r.readLine().toInt()){dec(r.readLine())}
    val patterns=List(r.readLine().toInt()){val v=r.readLine().split('|');ClassicHallucinationRule(dec(v[0]),v[1],v[2].toDouble(),dec(v[3]))}
    val f=ClassicHallucination(phrases,patterns)
    r.lineSequence().forEach { println(enc(f.clean(dec(it)))) }
}
