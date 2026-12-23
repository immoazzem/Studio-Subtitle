package com.studiosubtitle

/** Host-only oracle bridge. Preserves even empty slots. */
fun punctuationParityMain() {
    generateSequence(::readLine).forEach { line ->
        val texts = if (line=="-") emptyList() else line.split('\t').map { hex ->
            String(ByteArray(hex.length/2){hex.substring(it*2,it*2+2).toInt(16).toByte()}, Charsets.UTF_8)
        }
        val words=texts.mapIndexed { i,w ->
            StudioClassicBalancedWords.Word(listOf(i*2+1,i*2+2),w,i*20,i*20+20,(i%7+1)/8.0)
        }
        val out=StudioClassicBalancedPunctuation.merge(words)
        println(if(out.isEmpty()) "-" else out.joinToString("\t"){w ->
            val hex=w.text.toByteArray(Charsets.UTF_8).joinToString(""){"%02x".format(it.toInt() and 255)}
            "$hex;${w.ids.joinToString(",")};${w.startMs};${w.endMs};${w.confidence}"
        })
    }
}
object PunctuationParityCli {
    @JvmStatic fun main(args:Array<String>) = punctuationParityMain()
}
