package com.studiosubtitle
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.io.File
fun main(args: Array<String>) {
    val raw = File(args[0]).readBytes()
    val audio = FloatArray(raw.size / 4)
    ByteBuffer.wrap(raw).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(audio)
    val start = System.nanoTime()
    val result = WhisperSegFeatures.encode(audio)
    val body = ByteBuffer.allocate(result.size * 4).order(ByteOrder.LITTLE_ENDIAN)
    body.asFloatBuffer().put(result)
    File(args[1]).writeBytes(body.array())
    println("Features: ${result.size} floats, ${(System.nanoTime() - start) / 1e6} ms")
}
