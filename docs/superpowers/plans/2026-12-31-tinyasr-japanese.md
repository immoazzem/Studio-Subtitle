# TinyASR Japanese implementation plan

> **Execution:** Subagent-driven development with independently owned source files, followed by integration review and one focused public QA workflow.

**Goal:** Provide a Japanese-first offline TinyASR engine accessible in the existing Pipeline.
**Architecture:** Separate pinned Rust C API / JNI library, independent preset and verified file catalog, Kotlin orchestration of full-context file decode and word-to-cue mapping using existing Studio jobs and SRT storage.
**Tech stack:** Kotlin, Java I/O, C++17 JNI, Rust 1.91.1, Android API28+, NDK27, GitHub Actions.
**Spec:** docs/superpowers/specs/2026-12-31-tinyasr-japanese.md

## Constraints and review focus
- Independent engine; prior 13 routes unchanged.
- Verify both packed and unpacked byte identities (size + SHA-256); refuse any corruption or excess output.
- Preserve original audio/model bytes; cancellation never saves partial output.
- Respect audio duration including final padded/rounded upstream frames; reject backwards/invalid/unknown timing and keep punctuation.
- No unbounded input buffering, stale pointer access, JNI exceptions or misleading progress.

## Tasks
- [ ] Catalog and UI: add StudioTinyAsrModels.kt, StudioPresetPicker.kt, StudioPresets.kt and backup labeling; tests pin model/VAD and confirm 14 presets, 7 recipes and 16 unique asset files. Check compressed sizes/hash with official source, then test.
- [ ] Native: build-android-tinyasr.sh, prepare-tinyasr.sh, a separate native C++ C API/JNI wrapper, Gradle packaging; test invalid/closed handles, bounded finite PCM, actual full-context Japanese sample, native exports and arm64/x86_64 builds.
- [ ] Orchestration: StudioTinyAsr.kt, StudioTinyAsrPacking.kt, StudioTinyAsrTiming.kt, NativeAsr.kt, StudioJobs.kt, StudioModelTransfer.kt; write tests first (exact raw bytes, wrong source/pin, expansion bound, cancellation, Unicode joining/word timing, valid duration), then implement. Use NativeRecipe.TinyAsrJapanese with ja.tzf.gz. First/second pass use correct files and never route TinyASR to Whisper/FireRed. Real progress labels and existing Pause gate; leave original saved tracks untouched on interrupted decode. Run app host tests.
- [ ] Verification: independent API35 x86_64 debug instrumentation with real JNI and pinned Japanese model files and original neutral speech; native host and ARM64 cross-build, archive no weights; verify execution/logs and document exact SHA/limits. No hosted artifacts, no merge/release.
