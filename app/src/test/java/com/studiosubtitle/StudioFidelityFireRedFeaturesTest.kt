package com.studiosubtitle
import java.io.File
import org.junit.Assert.*
import org.junit.Test

class StudioFidelityFireRedFeaturesTest {
    @Test fun soundFilePcm16ScaledRoundAndClip() {
        val x=floatArrayOf(-1f,-.99999994f,-.5f,-1f/32768,-.5f/32768,-1e-9f,0f,1e-9f,.5f/32768,1f/32768,.5f,.99999994f,1f)
        val expected=shortArrayOf(-32768,-32768,-16384,-1,-1,-1,0,0,0,1,16384,32767,32767)
        assertArrayEquals(expected,StudioFidelityFireRedFeatures.pcm16(x))
        // libsndfile's clipping path rounds the signed 32-bit scaled value
        // first: a sub-half-LSB negative value is zero, not -1.
        assertArrayEquals(shortArrayOf(0,0,-1,0,0,0),
            StudioFidelityFireRedFeatures.pcm16(floatArrayOf(-5.96e-12f,-.5f/2147483648f,-.75f/2147483648f,0f,.5f/2147483648f,.75f/2147483648f)))
        assertThrows(IllegalArgumentException::class.java){StudioFidelityFireRedFeatures.pcm16(floatArrayOf(Float.NaN))}
        assertThrows(IllegalArgumentException::class.java){StudioFidelityFireRedFeatures.pcm16(floatArrayOf(1.01f))}
    }
    @Test fun referenceCmvnAndInputValidation() {
        val original=File.createTempFile("firered-cmvn-original", ".ark")
        original.deleteOnExit()
        javaClass.getResourceAsStream("/firered-cmvn-official.ark").use{input->
            requireNotNull(input); original.writeBytes(input.readBytes())
        }
        val cmvn=StudioFidelityFireRedFeatures.loadCmvn(original)
        val z=cmvn.apply(FloatArray(80))
        assertArrayEquals(intArrayOf(3223744179L.toInt(),3223572024L.toInt(),3224257626L.toInt(),3225054866L.toInt()),z.take(4).map{it.toRawBits()}.toIntArray())
        assertThrows(IllegalArgumentException::class.java){cmvn.apply(FloatArray(79))}
        assertThrows(IllegalArgumentException::class.java){cmvn.apply(FloatArray(80){Float.POSITIVE_INFINITY})}
        val tampered=File.createTempFile("firered-cmvn", ".ark")
        try{
            val bytes=original.readBytes();bytes[24]=(bytes[24].toInt() xor 1).toByte();tampered.writeBytes(bytes)
            assertThrows(IllegalArgumentException::class.java){StudioFidelityFireRedFeatures.loadCmvn(tampered)}
        }finally{tampered.delete()}
    }
    @Test fun cancellationAndShortInputFailBeforeNative() {
        val noFile=File("nonexistent-official-firered-cmvn.ark")
        for(n in intArrayOf(0,399,400,559)){
            assertThrows(IllegalArgumentException::class.java){StudioFidelityFireRedFeatures.extract(FloatArray(n),noFile)}
        }
        assertThrows(IllegalStateException::class.java){
            StudioFidelityFireRedFeatures.extract(FloatArray(560),noFile){error("cancelled")}
        }
    }
}
