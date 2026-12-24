package com.studiosubtitle

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** QA-only CLI uses actual native ORT JNI through the exact app-compatible Java API. */
internal object StableSileroCli {
    @JvmStatic fun main(args:Array<String>){
        require(args.size in 3..34)
        val model=File(args[0]);val output=File(args[1])
        require(output.isDirectory)
        for(path in args.drop(2)){
            val f=File(path)
            require(f.isFile&&f.length() in 4..(120L*16000*4)&&f.length()%4==0L)
            val bytes=f.readBytes()
            val pcm=ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            val arr=FloatArray(pcm.remaining()).also{pcm.get(it)}
            val result=StudioStableSileroOrt.scan(model,arr.size.toLong(),{ offset,count ->
                arr.copyOfRange(offset.toInt(),offset.toInt()+count)
            })
            val buf=ByteBuffer.allocate(4*result.size).order(ByteOrder.LITTLE_ENDIAN)
            result.forEach(buf::putFloat)
            File(output,f.name+".probs").writeBytes(buf.array())
            println("JAVA_ORT_STABLE_SILERO ${f.name}: ${result.size} exact source rows")
        }
    }
}
