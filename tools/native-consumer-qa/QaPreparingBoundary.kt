package com.studiosubtitle

import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Disposable neutral-fixture-only barrier, called synchronously immediately after the
 * actual DownloadManager.enqueue returned, before the positive ID preferences commit.
 * Never writes disk and never returns: even timeout/interruption cannot let the caller
 * finish that commit. Only the independent host may exercise the literal process death.
 */
internal object QaPreparingBoundary {
    data class Accepted(val id:Long,val token:String)
    private val armed=AtomicBoolean(false)
    private val published=AtomicReference<Accepted?>(null)
    private val accepted=CountDownLatch(1)
    private val noRelease=CountDownLatch(1)

    fun arm() {
        check(armed.compareAndSet(false,true) && published.get()==null)
    }

    fun awaitAccepted(seconds:Long):Accepted {
        check(armed.get() && seconds in 1L..150L)
        check(accepted.await(seconds,TimeUnit.SECONDS)) { "The actual Android enqueue did not reach PREPARING boundary" }
        return requireNotNull(published.get())
    }

    fun afterEnqueue(id:Long,token:String):Nothing {
        // No unarmed or malformed call is allowed to return to normal transfer work.
        if(!armed.get() || id<=0L ||
            runCatching{UUID.fromString(token).toString()==token}.getOrDefault(false)==false ||
            !published.compareAndSet(null,Accepted(id,token)))
            throw AssertionError("Unexpected QA enqueue boundary")
        accepted.countDown()
        try {
            noRelease.await(360,TimeUnit.SECONDS)
        } catch(e:InterruptedException) {
            throw AssertionError("QA enqueue boundary interrupted without host process death",e)
        }
        throw AssertionError("QA enqueue boundary timed out without host process death")
    }
}
