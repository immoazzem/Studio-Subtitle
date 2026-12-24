package com.studiosubtitle

import org.junit.Assert.*
import org.junit.Test

class StudioFidelityTinyAlignmentTest {
    private val a=StudioFidelityTinyAlignment

    // Highest attention lies on this path. The zero plateau forces the source's
    // strict diagonal/up/otherwise-left tie policy; preferring diagonal differs.
    @Test fun plateauUsesWhisperTieRule() {
        assertEquals(listOf(0 to 0,1 to 0,2 to 0,2 to 1,2 to 2,2 to 3),
            a.path(FloatArray(12),3,4))
    }

    @Test fun cropBeforeSoftmaxAndStandardizeBeforeDroppingSpecialRows() {
        // Six prefix rows, two retained time samples. Width=7 bypasses median
        // for two samples. In col 0 rows 0..2,5 favour frame 0; rows 3,4 frame 1.
        // Source includes ALL rows in mean/std but slices [3:-1] after.
        val qk=FloatArray(6*4) { i -> when (i%4) {
            0 -> if(i/4 in 3..4)0f else 2f;1 -> if(i/4 in 3..4)2f else 0f
            else -> 1000f
        } }
        val out=a.matrix(qk,1,6,4,5)
        assertArrayEquals(floatArrayOf(-1.41421356f,1.41421356f,-1.41421356f,1.41421356f),out,0.000005f)
    }

    @Test fun alignmentProbsUsePreviousTextRowAndExcludeSpecialVocabulary() {
        val logits=FloatArray(7*5)
        logits[3*5+1]=kotlin.math.ln(2.0).toFloat() // 2/(1+2+1)
        logits[3*5+4]=1000f
        logits[4*5+2]=kotlin.math.ln(4.0).toFloat() // 4/(1+1+4)
        logits[4*5+3]=2000f
        assertArrayEquals(floatArrayOf(0.5f,2f/3),a.tokenProbs(logits,intArrayOf(1,2),5,3),1e-6f)
    }

    @Test fun ordinaryVocabularyProbabilityUsesTargetFp32ReductionNotDouble() {
        val v=8193;val a=FloatArray(6*v){-18f}
        a[3*v]=0f
        // One dominant logit and thousands of small exponentials expose FP32 lost-low-bit order.
        // PyTorch's four-lane NEON reduction; exact-double denominator gives 0.99987527, not this.
        assertEquals(0.9999064207f,this.a.tokenProbs(a,intArrayOf(0),v,8192)[0],2e-7f)
        assertEquals(0.9998908043f,this.a.tokenProbs(a,intArrayOf(0),v,8192,8)[0],2e-7f)
        assertThrows(IllegalArgumentException::class.java){this.a.tokenProbs(a,intArrayOf(0),v,8192,3)}
    }

    @Test fun degenerateAttentionAndMissingColumnsCannotCreateTimings() {
        assertThrows(IllegalArgumentException::class.java){a.matrix(FloatArray(6*4),1,6,4,8)}
        assertThrows(IllegalArgumentException::class.java){a.matrix(FloatArray(6*4),1,6,4,1)}
    }

    @Test fun byteSplitJapaneseAndPinnedEmptyRankKeepTokenOwnershipAndBoundaries() {
        // The published multilingual rank file ends "= 50256"; Python base64 decodes
        // that row to b"". It is an ordinary empty text token, NOT the EOT (50257).
        val ids=intArrayOf(10,11,50256);val bytes=listOf(byteArrayOf(0xe6.toByte()),
            byteArrayOf(0x97.toByte(),0xa5.toByte()),byteArrayOf())
        val records=a.words(ids,floatArrayOf(0.2f,0.8f,0.4f),listOf(0 to 0,1 to 1,2 to 2,3 to 3)){
            bytes[ids.indexOf(it)]
        }
        assertEquals(listOf("日",""),records.map{it.text})
        assertEquals(listOf(listOf(10,11),listOf(50256)),records.map{it.ids})
        assertEquals(listOf(0 to 2,2 to 3),records.map{it.startTick to it.endTick})
        assertEquals(0.5,records.first().probability,1e-6)
    }
}
