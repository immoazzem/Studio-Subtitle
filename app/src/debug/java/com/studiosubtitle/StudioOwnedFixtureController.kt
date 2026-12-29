package com.studiosubtitle

import com.studiosubtitle.OwnedFixturePublication.Step
import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID

/** Lives with StudioApplication's ViewModel, not with an Activity. Commands are admitted once.
 * Opening (including a new process) never starts the network. The preference is a locator;
 * authority is always the marker + generation-locked, verified SQLite receipt. */
internal class StudioOwnedFixtureController(
    ctx: Context, private val prefs: SharedPreferences
) : StudioOwnedPipeline {
    private val worker = OwnedFixtureWorker(ctx)
    private val marker = ctx.noBackupFilesDir.toPath().resolve("studio-model-owner-v1")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Any()
    private val total = OwnedFixtureWorker.SPEC.total
    private val view = MutableStateFlow(StudioOwnedPanel("Checking QA transfer", null, total))
    override val panel = view.asStateFlow()
    private var generation: UUID? = null
    @Volatile private var capture: OwnedFixtureWorker.Capture? = null
    private enum class Phase { CHECKING, READY, STARTING, RECEIVING, PAUSING, PAUSED, RESUMING, SETTLING, VERIFIED, STAGED, PUBLISHING, PUBLISHED, RELEASING, SETTLED, HELD }
    private var phase = Phase.CHECKING
    private fun set(next: Phase, heading: String, position: Long?,
                    action: StudioOwnedPanel.Action = StudioOwnedPanel.Action.NONE, issue: String? = null) {
        // Called only while holding lock: a stale UI tap cannot start duplicate work.
        phase = next
        view.value = StudioOwnedPanel(heading, position, total, action, issue)
    }
    private fun held() = set(Phase.HELD, "QA transfer held", null)
    private fun observed(n: Long, issue: String? = null) = when {
        n == total -> set(Phase.VERIFIED, "Verified QA model", n)
        n in 1 until total -> set(Phase.PAUSED, "Paused QA model", n, StudioOwnedPanel.Action.RESUME, issue)
        else -> held()
    }
    private fun ownerHint(): UUID? {
        val raw = prefs.all["generation"] ?: return null
        check(raw is String && raw.length == 36)
        val id = UUID.fromString(raw)
        check(id.toString() == raw)
        return id
    }

    init {
        scope.launch {
            try {
                val id = ownerHint()
                if (id == null) {
                    val vacant = ExclusiveTransferSlot.attributes(marker) == null
                    synchronized(lock) {
                        if (vacant && worker.canStartClean()) set(Phase.READY, "Ready to download", 0L, StudioOwnedPanel.Action.START)
                        else held()
                    }
                } else {
                    val saved = worker.cold(id)
                    synchronized(lock) {
                        generation = id
                        when (saved.publication) {
                            OwnedFixturePublication.State.STAGED -> set(Phase.STAGED, "QA candidate staged", saved.count)
                            OwnedFixturePublication.State.PUBLISHED -> published()
                            OwnedFixturePublication.State.SETTLED -> settled()
                            else -> observed(saved.count)
                        }
                    }
                }
            } catch (_: Exception) { synchronized(lock) { held() } }
        }
    }

    private fun refusal(id: UUID, previous: Long): Boolean =
        previous > 0 && runCatching { ownerHint() == id && worker.inspect(id) == previous }.getOrDefault(false)

    private fun failed(previous: Long, retained: Boolean) {
        capture = null
        if (retained) observed(previous, "Resume refused; checkpoint kept") else held()
    }

    /** Cold inspection does not call track. A track is born only from an explicit Start/Resume. */
    private suspend fun track(id: UUID, previous: Long, active: OwnedFixtureWorker.Capture) {
        val running = if (previous == 0L) Phase.RECEIVING else Phase.RESUMING
        val title = if (previous == 0L) "Receiving QA model" else "Resuming QA model"
        synchronized(lock) {
            generation = id
            capture = active
            set(running, title, previous)
        }
        while (true) {
            val finished = synchronized(lock) {
                if (phase != running || capture !== active) return
                val done = !active.alive()
                // Atomically transfer ownership of the terminal reopen to this monitor.
                // Otherwise a queued Pause can race result() and contend with our own generation lock.
                if (done) set(Phase.SETTLING, "Checking QA transfer", previous)
                else if (active.hasReceivedPrefix() && view.value.action != StudioOwnedPanel.Action.PAUSE)
                    set(running, title, previous, StudioOwnedPanel.Action.PAUSE)
                done
            }
            if (finished) {
                // File/SQLite reopens run off the UI thread and outside the command lock.
                val durable = runCatching { active.result() }.getOrNull()
                val retained = durable == null && refusal(id, previous)
                synchronized(lock) {
                    if (phase == Phase.SETTLING && capture === active) {
                        capture = null
                        if (durable == total) observed(durable) else failed(previous, retained)
                    }
                }
                return
            }
            delay(60)
        }
    }
    override fun start() {
        synchronized(lock) {
            if (phase != Phase.READY) return
            set(Phase.STARTING, "Starting QA download", 0L)
        }
        scope.launch {
            try {
                check(ownerHint() == null)
                val id = worker.claim()
                check(prefs.edit().putString("generation", id.toString()).commit() && ownerHint() == id)
                track(id, 0L, worker.start(id))
            } catch (_: Exception) { synchronized(lock) { held() } }
        }
    }

    override fun pause() {
        val (active, previous, id) = synchronized(lock) {
            if ((phase != Phase.RECEIVING && phase != Phase.RESUMING) || view.value.action != StudioOwnedPanel.Action.PAUSE) return
            val c = capture ?: return
            val last = view.value.position ?: return
            val g = generation ?: return
            set(Phase.PAUSING, "Saving QA checkpoint", last)
            Triple(c, last, g)
        }
        scope.launch {
            try {
                val n = active.pause()
                synchronized(lock) { capture = null; observed(n) }
            } catch (_: Exception) {
                runCatching { active.close() }
                val retained = refusal(id, previous)
                synchronized(lock) { failed(previous, retained) }
            }
        }
    }

    override fun resume() {
        val (id, previous) = synchronized(lock) {
            if (phase != Phase.PAUSED) return
            val g = generation ?: return
            val last = view.value.position ?: return
            set(Phase.RESUMING, "Resuming QA model", last)
            g to last
        }
        scope.launch {
            try {
                check(ownerHint() == id)
                track(id, previous, worker.resume(id, previous, prefs.getLong("ceiling", Long.MAX_VALUE)))
            } catch (_: Exception) {
                val retained = refusal(id, previous)
                synchronized(lock) { failed(previous, retained) }
            }
        }
    }

    private fun published() = set(Phase.PUBLISHED, "QA fixture published; owner held", total)
    private fun settled() = set(Phase.SETTLED, "QA fixture settled", total)
    fun publishFixture() {
        val trace = OwnedFixturePublication.Trace { android.util.Log.i("OwnedPubDiag", it) }
        trace.at(Step.ENTRY)
        val id = synchronized(lock) {
            if (phase != Phase.VERIFIED && phase != Phase.STAGED) {
                trace.at(Step.DISPATCH_REJECT_PHASE); return
            }
            val g = generation ?: run { trace.at(Step.DISPATCH_REJECT_GENERATION); return }
            set(Phase.PUBLISHING, "Publishing QA fixture", total)
            g
        }
        scope.launch {
            try {
                trace.at(Step.OWNER_HINT)
                check(ownerHint() == id)
                worker.publish(id, trace) {
                    // A private diagnostic can delay the commit point, never waive a check.
                    if (prefs.getBoolean("holdBeforeRename", false)) {
                        trace.at(Step.WAIT_ARMED)
                        synchronized(lock) { set(Phase.PUBLISHING, "QA candidate waiting before rename", total) }
                        val deadline = android.os.SystemClock.elapsedRealtime() + 120_000
                        while (prefs.getBoolean("holdBeforeRename", false)) {
                            if (android.os.SystemClock.elapsedRealtime() >= deadline)
                                throw java.io.IOException("Unreleased QA pre-rename hold")
                            Thread.sleep(50)
                        }
                    } else trace.at(Step.WAIT_NOT_ARMED)
                }
                trace.at(Step.COMPLETE)
                synchronized(lock) { published() }
            } catch (e: Exception) { trace.refusal(e); synchronized(lock) { held() } }
        }
    }
    fun settleFixture() {
        val id = synchronized(lock) {
            if (phase != Phase.PUBLISHED) return
            val g = generation ?: return
            set(Phase.RELEASING, "Settling QA fixture", total)
            g
        }
        scope.launch {
            try {
                check(ownerHint() == id)
                worker.settle(id)
                synchronized(lock) { settled() }
            } catch (_: Exception) { synchronized(lock) { held() } }
        }
    }

    override fun bufferedForQa(): Long = capture?.receivedPrefixDiagnostics() ?: 0L
}
