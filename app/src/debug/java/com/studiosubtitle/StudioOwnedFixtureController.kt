package com.studiosubtitle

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
    private enum class Phase { CHECKING, READY, STARTING, RECEIVING, PAUSING, PAUSED, RESUMING, VERIFIED, HELD }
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
                        if (vacant) set(Phase.READY, "Ready to download", 0L, StudioOwnedPanel.Action.START)
                        else held()
                    }
                } else {
                    val n = worker.inspect(id)
                    synchronized(lock) { generation = id; observed(n) }
                }
            } catch (_: Exception) { synchronized(lock) { held() } }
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
                // If persistence fails, keep the exact marker. Never retry a claim or guess.
                check(prefs.edit().putString("generation", id.toString()).commit() && ownerHint() == id)
                val active = worker.start(id)
                synchronized(lock) {
                    generation = id
                    capture = active
                    set(Phase.RECEIVING, "Receiving QA model", 0L)
                }
                while (true) {
                    val watching = synchronized(lock) {
                        if (phase != Phase.RECEIVING || capture !== active) false
                        else if (!active.alive()) {
                            capture = null
                            held()
                            false
                        } else {
                            if (active.hasReceivedPrefix() && view.value.action != StudioOwnedPanel.Action.PAUSE)
                                set(Phase.RECEIVING, "Receiving QA model", 0L, StudioOwnedPanel.Action.PAUSE)
                            true
                        }
                    }
                    if (!watching) break
                    delay(80)
                }
            } catch (_: Exception) { synchronized(lock) { held() } }
        }
    }

    override fun pause() {
        val active = synchronized(lock) {
            if (phase != Phase.RECEIVING || view.value.action != StudioOwnedPanel.Action.PAUSE) return
            val c = capture ?: return
            set(Phase.PAUSING, "Saving QA checkpoint", 0L)
            c
        }
        scope.launch {
            try {
                val n = active.pause()
                synchronized(lock) { capture = null; observed(n) }
            } catch (_: Exception) {
                runCatching { active.close() }
                synchronized(lock) { capture = null; held() }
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
                worker.resume(id, prefs.getLong("ceiling", Long.MAX_VALUE))
                val n = worker.inspect(id)
                check(n == total)
                synchronized(lock) { observed(n) }
            } catch (_: Exception) {
                val retained = runCatching { ownerHint() == id && worker.inspect(id) == previous }.getOrDefault(false)
                synchronized(lock) {
                    if (retained) observed(previous, "Resume refused; checkpoint kept") else held()
                }
            }
        }
    }

    override fun bufferedForQa(): Long = capture?.receivedPrefixDiagnostics() ?: 0L
}
