    // Capture the previous Job on Main; running=false precedes refresh() and is not a join.
    internal suspend fun awaitClassicLongTrialIdle() {
        work?.join()
    }

    // Disposable instrumentation-only detour. Do not apply to a release source tree.
    internal fun startClassicLongTrial(
        recognize: (File, Long, () -> Unit) -> List<Cue>?,
        beforeCommit: () -> Unit = {},
    ) {
        val selected = _state.value
        val p = selected.active?.takeIf { it.mode == StudioMode.VIDEO || it.mode == StudioMode.AUDIO } ?: return
        val rev = synchronized(store) {
            if (selected.savedCues || store.hasCues(p.id)) return
            revisions[p.id] ?: 0L
        }
        val gate = java.util.concurrent.atomic.AtomicInteger(0) // pending=0, cancelled=1, committing=2
        runWork("Preparing Classic long trial", background = true, pausable = true) { checkpoint ->
            check(classicLongTrialGate.compareAndSet(null, gate))
            try {
                checkpoint()
                // This trial never downloads, decodes source media or modifies the normalized audio.
                val wav = store.audioFile(p)
                val n = StudioMedia.wavSampleCount(wav)
                check(n in 480_001L..9_600_000L) { "Expected a complete normalized long trial WAV." }
                progress("Recognizing Japanese · Classic long trial", null)
                val cues = recognize(wav, n, checkpoint)?.toList().orEmpty()
                checkpoint()
                check(cues.isNotEmpty() && StudioClassicPreviewAssets.validCues(cues, n)) {
                    "Classic long trial returned incomplete or invalid timing. No subtitles were saved."
                }
                beforeCommit()
                checkpoint()
                progress("Saving Classic long trial subtitles", null)
                synchronized(store) {
                    check(_state.value.active == p && (revisions[p.id] ?: 0L) == rev && !store.hasCues(p.id)) {
                        "The project or its subtitles changed. Existing subtitles were kept."
                    }
                    if (!gate.compareAndSet(0, 2)) throw CancellationException("Trial cancelled before commit.")
                    store.saveCues(p.id, cues, verify = true)
                    _state.update {
                        if (it.active == p) it.copy(cues = cues, savedCues = true, hasRawJapanese = false,
                            info = "${cues.size} Classic long trial subtitles ready.") else it
                    }
                }
            } finally {
                classicLongTrialGate.compareAndSet(gate, null)
            }
        }
    }

