package com.studiosubtitle

enum class StudioJobControl { UNAVAILABLE, RUNNING, PAUSING, PAUSED, STOPPING }

/** Worker waits only inside an existing synchronous processing checkpoint, never on UI. */
internal class StudioPauseGate(
    private val nowNs: () -> Long = System::nanoTime,
    private val publish: (StudioJobControl) -> Unit,
) {
    private val monitor = java.lang.Object()
    private var phase = StudioJobControl.UNAVAILABLE
    private var active = false
    private var pausedSinceNs: Long? = null
    private var totalPausedNs = 0L

    fun activeTimeNs(): Long = synchronized(monitor) {
        val now = nowNs()
        now - totalPausedNs - (pausedSinceNs?.let { now - it } ?: 0L)
    }

    private fun transition(next: StudioJobControl) {
        if (phase == StudioJobControl.PAUSED && next != phase) {
            pausedSinceNs?.let { totalPausedNs += nowNs() - it }
            pausedSinceNs = null
        }
        if (next == StudioJobControl.PAUSED && phase != next) pausedSinceNs = nowNs()
        phase = next
        publish(next)
    }

    fun begin(canPause: Boolean) = synchronized(monitor) {
        totalPausedNs = 0L
        pausedSinceNs = null
        active = true
        transition(if (canPause) StudioJobControl.RUNNING else StudioJobControl.UNAVAILABLE)
    }

    fun toggle() = synchronized(monitor) {
        when (phase) {
            StudioJobControl.RUNNING -> transition(StudioJobControl.PAUSING)
            StudioJobControl.PAUSING, StudioJobControl.PAUSED -> {
                transition(StudioJobControl.RUNNING)
                monitor.notifyAll()
            }
            else -> Unit
        }
    }

    fun stop(cancel: () -> Unit) = synchronized(monitor) {
        if (active) transition(StudioJobControl.STOPPING)
        try { cancel() } finally { monitor.notifyAll() }
    }

    fun finish() = synchronized(monitor) {
        active = false
        transition(StudioJobControl.UNAVAILABLE)
        monitor.notifyAll()
    }

    fun checkpoint(checkCancellation: () -> Unit) = synchronized(monitor) {
        checkCancellation()
        if (phase == StudioJobControl.PAUSING) transition(StudioJobControl.PAUSED)
        while (phase == StudioJobControl.PAUSED) {
            // Coroutine/view-model cancellation does not necessarily interrupt an IO thread.
            monitor.wait(100L)
            checkCancellation()
        }
        checkCancellation()
    }
}
