package com.studiosubtitle

import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.SECONDS
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class StudioPauseGateTest {
    @Test fun pausingReachesCheckpointAndResumeContinues() {
        val paused = CountDownLatch(1)
        val gate = StudioPauseGate { if (it == StudioJobControl.PAUSED) paused.countDown() }
        gate.begin(true)
        gate.toggle()
        val work = FutureTask { gate.checkpoint {}; true }
        Thread(work).apply { isDaemon = true }.start()
        assertTrue(paused.await(2, SECONDS))
        assertFalse(work.isDone)
        gate.toggle()
        assertTrue(work.get(2, SECONDS))
        gate.finish()
    }

    @Test fun stopWakesPausedWorkerWithoutLettingItProceed() {
        val cancelled = AtomicBoolean(false)
        val paused = CountDownLatch(1)
        val gate = StudioPauseGate { if (it == StudioJobControl.PAUSED) paused.countDown() }
        gate.begin(true)
        gate.toggle()
        val work = FutureTask {
            try {
                gate.checkpoint { if (cancelled.get()) throw CancellationException() }
                false
            } catch (_: CancellationException) { true }
        }
        Thread(work).apply { isDaemon = true }.start()
        assertTrue(paused.await(2, SECONDS))
        gate.stop { cancelled.set(true) }
        assertTrue(work.get(2, SECONDS))
        gate.finish()
    }

    @Test fun activeTimeDoesNotChargePausedTime() {
        val now = java.util.concurrent.atomic.AtomicLong(10L)
        val paused = CountDownLatch(1)
        val gate = StudioPauseGate(now::get) { if (it == StudioJobControl.PAUSED) paused.countDown() }
        gate.begin(true)
        val start = gate.activeTimeNs()
        now.set(20L)
        gate.toggle()
        val work = FutureTask { gate.checkpoint {}; gate.activeTimeNs() }
        Thread(work).apply { isDaemon = true }.start()
        assertTrue(paused.await(2, SECONDS))
        now.set(1_000L)
        assertEquals(10L, gate.activeTimeNs() - start)
        gate.toggle()
        assertEquals(10L, work.get(2, SECONDS) - start)
        now.set(1_025L)
        assertEquals(35L, gate.activeTimeNs() - start)
        gate.finish()
    }

    @Test fun nextJobStartsCleanAndUnpausableJobCannotEnterPause() {
        val phases = mutableListOf<StudioJobControl>()
        val gate = StudioPauseGate(publish = phases::add)
        gate.begin(true)
        gate.toggle()
        gate.finish()
        gate.begin(false)
        gate.toggle()
        gate.checkpoint {}
        gate.finish()
        gate.begin(true)
        gate.checkpoint {}
        assertEquals(listOf(StudioJobControl.RUNNING, StudioJobControl.PAUSING, StudioJobControl.UNAVAILABLE,
            StudioJobControl.UNAVAILABLE, StudioJobControl.UNAVAILABLE, StudioJobControl.RUNNING), phases)
    }
}
