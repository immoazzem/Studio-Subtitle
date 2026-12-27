# FireRed detector Pause and Stop on Android

**Scope:** the ordinary media project's FireRedVAD detection stage, not recognition or forced alignment. This is an isolated QA branch. The tested input was nine seconds of generated silence and the application's pinned 2,357,952-byte trained detector. The CI-only recognizer stand-ins are inert; neither recognizer is invoked. No full-sized ASR/aligner weights, account data, signing keys, or release artifacts were used.

## Reproduction

Starting from the cumulative export checkpoint [16b18eef](https://github.com/immoazzem/Studio-Subtitle/commit/16b18eef5b53f07ce488700f3782da2612953cf5), the test-only change [f2a3d09b](https://github.com/immoazzem/Studio-Subtitle/commit/f2a3d09bc7c6467914dc5c234956ff8de3dacafa) made the problem observable. A saved media project is reopened through the normal UI, **Project tools → Transcribe again → Run again** is selected, and **Pipeline** supplies the actual Pause/Resume/Stop controls. The two ordinary native paths return either a list of speech spans (Turbo) or raw, unsmoothed per-frame probabilities (Chronos).

[Red run 52095398135, Android job 161083691317](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52095398135/job/161083691317): both uninterrupted controls passed. After Stop the ordinary path completed an additional trained DFSMN block. After Pause both Chronos cases also crossed that block, still in *Pausing…*. All three intervention tests failed for these reasons; the old code did not check the job until it returned from a whole native window.

## Fix and verification

[Product and tested commit 0eac9947](https://github.com/immoazzem/Studio-Subtitle/commit/0eac9947da03424351131d51cfdb0dd74826d4c2) adds synchronous per-call control to the two detector routes. FireRed performs CPU feature, linear and FSMN work; it does not use a ggml execution graph. The caller checks the job at completed layer boundaries after workers have joined. On Pause, that caller can wait with the native state intact. On Stop, the detector returns a distinct interrupted status without producing a result. Kotlin maps interruption to cancellation and also checks cancellation after a successful native return. The legacy detector APIs, recipes, windowing and arithmetic remain unchanged.

[Green run 52097101968, Android job 161089198072](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52097101968/job/161089198072): five API 35 x86_64 tests passed (192 MiB Java heap). Both direct controls and the two fresh runs after Stop returned the same 898 F32 probabilities, byte-for-byte equal to the pre-fix controls (3,592 bytes; SHA-256 `cb8812ede772fe2ecd8991a11b3287f4bdb8fd2b7802da727452066435d0c094`). For silence the span API returned zero spans and the probability API returned all 898 frames. Unchanged-catalog host suite: **336 passed, 1 skipped**, no failure/error; debug lint and debug/instrumentation builds succeeded.

| UI action on a running native call | Observed result |
| --- | --- |
| Turbo: Stop after the initial FSMN | Native status **1** before another residual block, zero outputs; fresh same-project retry returned normal status **0**. |
| Chronos: Pause → Home → return → Resume → Stop | Paused before the first residual; the app process used **367 ms CPU / 2,001 ms wall** in the background. Resume reached the next computed residual; Stop returned status **1** before final output. Fresh retry returned the original probabilities. |
| Chronos: Stop while already paused | Returned status **1** without Resume, another residual, or a partial output. |

All three interrupted journeys observed native destruction and terminal cancellation rather than a detection failure. The input file descriptors and private verification scratch were released; no live transcript leaked into the next run. The saved WAV and previous raw Japanese, edited Japanese and English tracks remained byte-identical.

[ARM64 job 161089197701](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52097101968/job/161089197701) cross-compiled the production recognition JNI without test rendezvous. The AArch64 ELF exports both detector entries; it was **not executed on a phone**. Test-only rendezvous in the x86_64 build observe two completed numerical stages and let UI actions be issued deterministically. They do not set an abort flag, supply a computed result, or implement the product checkpoint. This proves boundary behavior, not interruption inside a single kernel or an absolute time/thermal guarantee.

## Still outside this result

The separate Chronos Japanese forced aligner only runs after a recognizer emits text. Neither an empty recognizer result nor feeding invented cues would exercise that ordinary project path. [Existing Chronos notes](../chronosjav-android.md) describe previous trained Linux x64 alignment evidence, not Android alignment control. Trained Android ASR/forced alignment, device-specific performance and install-over signing remain separate release gates. No merge, release or deployment.
