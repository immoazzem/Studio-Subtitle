package com.studiosubtitle
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
private fun load(path: String): FloatArray {
    val buffer = ByteBuffer.wrap(File(path).readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
    return FloatArray(buffer.remaining()).also { buffer.get(it) }
}
fun main(args: Array<String>) {
    WhisperSegRuntime.open(File(args[0]), threads = 2).use { detector ->
        for (fixture in listOf("silence", "speech")) {
            val audio = load("$fixture.raw")
            val p = detector.probabilities(audio)
            check(p.size == 1500 && p.all { it in 0f..1f })
            val body = ByteBuffer.allocate(p.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            body.asFloatBuffer().put(p)
            File("$fixture.detected").writeBytes(body.array())
            val segments = WhisperSegDecoder.segments(p, audio.size.toLong(),
                WhisperSegDecoder.Settings(.25f, 100, 100, 4000, 100, 100))
            println("$fixture: ${segments.size} speech spans in ${audio.size / 16000.0} seconds")
            check(segments.zipWithNext().all { (a, b) -> a.end <= b.start })
            check(segments.all { it.start >= 0 && it.end <= audio.size.toLong() && it.end > it.start })
            if (fixture == "speech") check(segments.isNotEmpty())
            if (fixture == "silence") check(segments.isEmpty())
        }
    }
}
