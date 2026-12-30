package com.studiosubtitle

import android.content.Context
import android.os.Process
import android.os.SystemClock
import android.util.AtomicFile
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean

/** Disposable scheduling microscope. No model path, bytes, admission bypass, unlock,
 * or replacement result. The external process samples actual locks at each boundary. */
internal object QaCleanupTrace {
    @Volatile private var marks:File?=null
    private val released=AtomicBoolean(false)
    private val observed=AtomicBoolean(false)
    private val heldOnce=AtomicBoolean(false)
    private val inFinal=ThreadLocal<Boolean>()

    fun arm(ctx:Context) {
        check(marks==null)
        val dir=File(ctx.cacheDir,"lease-qa")
        check(dir.isDirectory && File(dir,"gate-close").isFile)
        marks=dir
    }
    private fun value(dir:File,name:String,v:String) {
        val atom=AtomicFile(File(dir,name));val out=atom.startWrite()
        try { out.write((v+"\n").toByteArray(Charsets.US_ASCII));atom.finishWrite(out) }
        catch(t:Throwable){atom.failWrite(out);throw t}
    }
    private fun boundary(dir:File,label:String) {
        value(dir,label+"-seq",QaJobTrace.count().toString())
        value(dir,label,Process.myPid().toString())
    }
    private fun outside(dir:File,name:String) {
        val end=SystemClock.elapsedRealtime()+90_000L
        while(!File(dir,name).isFile){
            check(SystemClock.elapsedRealtime()<end){"missing independent cleanup probe: "+name}
            SystemClock.sleep(15)
        }
    }
    fun afterSourceClosed() {
        val dir=marks ?: return
        check(released.compareAndSet(false,true))
        boundary(dir,"trace-source-closed");outside(dir,"allow-trace-source")
    }
    fun aroundFinalRefresh(action:()->Unit) {
        val dir=marks
        if(dir==null || !released.get()) { action();return }
        check(observed.compareAndSet(false,true))
        // Only this thread's call of refresh() in runWork.finally participates.
        inFinal.set(true)
        try {
            action()
            check(heldOnce.get()){"real refresh did not inspect selected detector"}
            boundary(dir,"trace-refresh-done")
        } finally { inFinal.remove() }
    }
    fun afterReadinessAcquired() {
        if(inFinal.get()!=true || !heldOnce.compareAndSet(false,true))return
        val dir=checkNotNull(marks)
        // Called after the terminal authority constructor returns to withBanks;
        // neither admission nor BoundModelJob.ACTIVE is held while the host probes.
        boundary(dir,"trace-ready-held");outside(dir,"allow-trace-readiness")
    }
    fun <T> role(name:String,action:()->T):T {
        val previous=QaJobTrace.setRole(name)
        return try { action() } finally { QaJobTrace.setRole(previous) }
    }
}
