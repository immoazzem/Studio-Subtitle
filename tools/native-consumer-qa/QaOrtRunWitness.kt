package com.studiosubtitle

import ai.onnxruntime.OrtException
import android.os.Process

/** No result substitution, retry or artificial native run delay. */
internal object QaOrtRunWitness {
    fun <T> observe(call:()->T):T {
        val id=Process.myPid().toString()
        QaNativeLease.mark("run-"+id,Thread.currentThread().id.toString())
        try {
            val result=call()
            QaNativeLease.mark("result-"+id,"RETURNED")
            return result
        } catch(e:OrtException) {
            QaNativeLease.mark("result-"+id,"ORT:"+e.message)
            throw e
        }
    }
    fun logits(values:FloatArray){
        QaNativeLease.mark("logits-"+Process.myPid(),values.size.toString()+" "+values.minOrNull()+" "+values.maxOrNull())
    }
}
