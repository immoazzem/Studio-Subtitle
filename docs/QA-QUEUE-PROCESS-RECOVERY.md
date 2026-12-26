# Queue retry after Android kills the process

A queue item now records **which project and source revision it actually opened**. This binding is committed before extracting or recognizing audio. It is separate from the completion receipt that enables **Open subtitles**.

After process death, open **Queue → Retry → Run queue**. No partial live preview is published. Studio starts the unfinished file again from its complete, validated private WAV, even if the original was moved or removed. If that WAV is missing or invalid, Studio can rebuild it only from a source that still matches the project's fingerprint. If the source has changed, add the new file as a new item rather than silently attaching its subtitles to the old attempt. Saved subtitles are not rerun by Queue.

A queued item from a build that never recorded its project ID still needs its original readable source on the next attempt. The app does not pick a project just because another file has the same name or URI.

## Reproduction

- Base: `qa/no-speech-recovery` at `0f3475f24aba39a9528e11ab6f7d80e6ede6511d`. Candidate: `qa/queue-process-recovery`; not merged into main.
- Test first: `59ffce1225e6341184cfba20941fe673c68786bc`, [run 51897088859 / job 160451666579](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51897088859/job/160451666579). After a real force-stop, a deleted source made Retry fail despite a complete private WAV. Replacing the source at its old URI made Retry wrongly report Complete despite a different source revision. An additional control timed out at its pre-kill checkpoint on this red run; it is not counted as device evidence.
- Tested source: `92f9de783e1a15b3a36f39de533e06e386169a9d`, [run 51898605717 / job 160456517786](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51898605717/job/160456517786).

### How the device test works

All cases use eight seconds of digital silence. The deleted/replaced cases use real MediaStore rows. The two intact-source controls use a private file exposed to the same UID through the app’s existing content provider; no URI is shared. The Queue fixture seeds the source selection only; the initial **Run queue**, reopened **Interrupted**, explicit **Retry**, second **Run queue** and **Open subtitles** are ordinary activity controls. Studio itself prepares and validates the 16 kHz mono WAV. The isolated x86_64 debug build uses the previously tested gated detector/decoder fixture with three known cue replies. No ASR/VAD model downloads and no personal media.

The harness waits for the second recognition group to be blocked and the first preview cue to exist. It checks the project's on-disk tracks, validates the private WAV against the original test bytes, and records the target PID. The host runs `am force-stop` and verifies that PID disappeared. A different process opens the same persisted app data. Every queued case must show Interrupted and attempt one first, without an Open button; only Retry followed by Run queue advances the attempt.

### Verified results

All **four** post-kill UI journeys passed and all four pre-kill markers were witnessed.

| Case | Observed outcome |
| --- | --- |
| Original removed; complete private WAV | Attempt two reused the byte-identical WAV. **Open subtitles** opened the original project ID with exactly the three expected staged raw and edited cues; it did not append the old preview. |
| Different source at the old URI; private WAV invalid | Attempt two failed **before decoding**. The row stayed retryable, no new project or tracks appeared, and **Open subtitles** was absent. |
| Original still matches; private WAV truncated to a header | Attempt two rebuilt the complete WAV from the original and opened the same project with exactly the expected three cues. |
| Ordinary Studio rerun of a project with prior tracks | After the kill, the original Japanese SRT, Japanese edits, English and recovery WAV were byte-identical. The editor reopened with the earlier edits and English; no partial live line persisted. |

With the unmodified production descriptors, debug lint passed and the host suite recorded 330 tests: **329 passed, one skipped, no failures or errors**. The isolated debug app and instrumentation APK built. The runner was the repository’s standard public `ubuntu-24.04` runner; no deliverable APK was published.

## Boundaries

Force-stop **during recognition** on an Android API 35 x86_64 emulator is not a Samsung/ARM64 or real-model decoder test, a device reboot, an automatic resume of the decoder from its last token, or proof against interruption between the final edited/raw file writes. Studio's existing fingerprint combines the provider URI, available size/modification metadata and sampled bytes. It is not a whole-file digest and does not promise detection of a same-size middle-only edit when a provider hides modification times. This change does not migrate existing projects or change that fingerprint. Normalization and disk persistence are real. All fixture source and model-descriptor substitutions are confined to the disposable instrumentation build; no signed update, release or deployment.
