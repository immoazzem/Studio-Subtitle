# Classic Balanced large-v2 debug app job entry — Dec 24 2026

On private QA branch only; based on e031a2a98832484d8f736b15ff5acd081793b3f9. No change to main, stable signing workflow, presets, Tiny recognition path, normal queue, or release. No APK published or actual device test.

## App integration

The existing **Studio > Classic preview** card gains a distinct **Try Balanced QA** confirmation ONLY for debuggable builds; the ViewModel independently rejects the call in non-debuggable builds. The dialog explains the roughly 3.09 GB model download and experimental scope. Uses the existing real foreground/background job path, pause/stop gate, recovered normalized WAV, exact project revision and WAV size/modified verification, no-overwrite atomic cue save, and cancellation-before-commit gate shared by the long Tiny preview. No automatic fallback to Tiny, silent trimming, or normal preset rerouting.

New StudioClassicBalancedJob adapter runs the existing preview Silero V6 detector (400 ms silence, 100 ms pad; not a desktop VAD parity claim) then pinned large-v2 CPU INT8_FLOAT32 committed word/timestamp pipeline with one verified scoped native session. Accepts 1–120 seconds inclusive; bounded checkpoints only. Requires available system memory of at least 4 GiB and system threshold, checked before VAD/large-model preparation and again before native decode. This floor is deliberately conservative relative to the measured ~3 GiB host peak; it is NOT a verified S24 RAM requirement or guarantee. The model remains verified via existing exact manifest/cache lease and no Tiny substitution.

Speech scan must supply ordered contiguous probabilities and all expected rows. Empty mapped speech or non-frame-aligned/substride extent stops before large-v2 download; conservative QA intentionally refuses unaligned detected speech rather than truncate/extend. All committed mapped frames, window/token counts, timing bounds, cues and in-memory recognizer-spacing SRT must pass before the shared app job can commit cues. Incomplete output never persists; old audio and subtitles are retained. Normal app subtitle export still uses existing app serializer, not a new independent SRT export claim.

## Test evidence

Host Kotlin compiler 2.0.21, JUnit 4.13.2. Red exact parent sources fail to compile the new job tests because no app adapter exists. Green **7/7** new adapter tests (real Silero span state machine and actual bounded timing orchestration with synthetic native transport): duration/resource gate, available-memory floor, no large model download on silence/unaligned map, bad row order, complete measured timeline, invalid claimed COMPLETE rejected, cancellation after model preparation. Broader compilation from exact QA source plus existing related host tests: **58/58** across job, cache leases, cache publication, model copy, native verification, Silero span and word/timing calculation. Existing URL constructor deprecation warning only. Full Gradle/Android UI and runtime not executed (cloud has no Android SDK/Gradle; only cached host compiler). No test substitutes actual on-device inference.

## Remaining

Actual corrected long native inference still requires durable model/runtime capacity. Cloud has repeatedly lost 3 GB cache; no third download, no GitHub Actions quota verification or paid CI. The QA branch is now app-entry integrated and ready for Android compile and a neutral fixture on actual ARM64 once authorized infrastructure is available. Validate real detector/extent compatibility (unaligned maps remain a known hold), measured cue/export parity, task lifecycle, peak RSS, and identical installed signing identity before stable delivery. User does not need to install anything now.
