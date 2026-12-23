package com.studiosubtitle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Test-only CLI: builds legal synthetic CTA1 paths for supplied token IDs. */
fun main(args:Array<String>) {
    val lookup=StudioClassicBalancedWords.loadVocabulary(File(args[0]))
    generateSequence(::readLine).forEach { line ->
        val ids=line.split(',').map(String::toInt)
        val n=ids.size; val frames=2*(2*n+1)
        val rows=(0 until n).flatMap{listOf(it to 2*it,it to 2*it+1)} + (n to 2*n)
        val b=ByteBuffer.allocate(16+20+4*n+4*n+8*rows.size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0x31415443).putInt(20+4*n).putInt(n).putInt(rows.size)
        b.putInt(0x314c5443).putInt(0).putInt(n).putFloat(-.1f).putFloat(.2f)
        ids.forEach{b.putInt(it)};(0 until n).forEach{b.putFloat((it%9+1)/10f)}
        rows.forEach{b.putInt(it.first).putInt(it.second)}
        try{
            val r=StudioClassicBalancedAlignment.parse(b.array(),frames)
            val words=StudioClassicBalancedWords.map(r,token=lookup)
            print("OK")
            words.forEach { w ->
                val hex=w.text.toByteArray(Charsets.UTF_8).joinToString(""){"%02x".format(it.toInt() and 255)}
                print("\t${w.ids.joinToString(",")};$hex;${w.startMs};${w.endMs};${w.confidence}")
            }
            println()
        }catch(e:IllegalArgumentException){println("REJECT")}
    }
}
