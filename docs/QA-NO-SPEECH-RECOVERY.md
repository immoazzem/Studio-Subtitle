# A no-speech retry must not erase a saved subtitle project

On a media project, **Project tools → Transcribe again → Run again** only replaces existing work if there is usable subtitle output. No detected lines (or no usable lines after cleanup) now leaves the previous Japanese edits, original Japanese SRT and English track alone. A first run with no output keeps the recovery WAV and **Transcribe saved audio**; it doesn't publish an empty track or send the user to a blank editor. A new raw-only result can still be saved for export when there is no existing result to displace.

Older builds could save an empty cue array plus an empty raw SRT on silent media. Studio and Queue now distinguish these empty files from a real saved Japanese track or nonempty raw SRT. Queue does not skip the job and label it complete on that evidence. A no-output queue attempt offers **Retry**, not **Open subtitles**. Old empty files are not deleted or rewritten merely by opening a project. This prevents loss on new attempts; it cannot reconstruct work already overwritten by an older version.

## Reproduction and verification

Cumulative base: `qa/pipeline-live-cues` at `4e3c4e880dc1bc0bcd0e4529382e0f7d7dd29a51`. This candidate is on `qa/no-speech-recovery`, not main.

- Test-first red: `0e515fd6f025201897a997a912f61df0e67ae506`, [run 51891281974 / job 160433068381](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51891281974/job/160433068381). All four actual-activity regression tests failed where expected. Real FireRed returned no speech. The raw file became zero bytes and the saved edits changed; English was not rewritten. A separate raw-only original was truncated. A first run published empty files. A legacy empty marker reopened in the editor. Host tests and lint were green before the isolated detector build.
- Tested source: `e1294ef651328c27b462f5d2ada5bf4e37411266`, [run 51892760502 / job 160437795908](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51892760502/job/160437795908). **5/5 Android API 35 x86_64 journeys passed.** With the unmodified production catalog, debug lint passed and 330 host tests ran: 329 passed, one skipped, no failures or errors. The emulator's debug app and instrumentation APK built successfully.

### What ran in the app

1. A saved audio project had an original SRT, Japanese edits and an English translation. After real speech detection on three seconds of digital silence, the rerun reported that it kept the saved subtitles. All three file digests, the visible Japanese cues, saved English and recovery WAV stayed unchanged.
2. The same action on a project whose only usable output was its original SRT preserved it.
3. A new project ran the same silent recovery audio **twice** through the normal transcription button. No subtitle files were created; the same audio and retry action remained.
4. A cold-launch fixture contained an older empty cue array/zero-byte original and a restored queue entry for the same MediaStore audio. The project opened at **Transcribe saved audio**, not in a blank editor. **Run queue → Retry → Run queue** actually ran detection both times, reported attempts one and two as retryable, never offered **Open subtitles**, and left existing files alone.
5. A positive speech control sent the [previously credited nine-second Google FLEURS fixture, CC BY 4.0](../tools/classic-fidelity-decoder-qa/FIDELITY-TINY-DECODER-QA.md) through the same ordinary project action. The real detector found speech and advanced to ASR loading, unlike silence. The intentionally invalid ASR placeholder was rejected by the native loader, and the three saved subtitle tracks stayed unchanged. No decoder transcript is asserted or supplied.

The four host policy cases separately cover fresh silence, silence with saved work, an all-filtered candidate with saved work, and preserving the existing first-time raw-only export behavior.

### Boundaries

This used the production CrispASR recognition JNI cross-compiled for x86_64 and the ordinary project's pinned, byte- and digest-verified 2,357,952-byte FireRed GGUF. Only the ordinary ASR descriptor was replaced in the **temporary CI build** by a 20-byte placeholder. The speech control used a hash-checked 576,000-byte float32 fixture converted locally to PCM16; no user's media, transcripts, account or device was used. Neither media nor model weights were published as an artifact.

This verifies real detection and recovery, **not successful ASR inference or live model-generated cues**. The previous Fidelity Tiny evidence was a separate debug project action with separately provisioned graphs, not a selectable Tiny model on the ordinary media path. This test did not stand in Tiny weights for a named production ASR model. It does not prove acoustic accuracy, repair previously erased tracks, establish crash-atomic writes during a successful two-file save, or establish physical ARM Android/S24 or large-v2 parity. No main merge, signed release, settings/permission change, deployment or spend.
