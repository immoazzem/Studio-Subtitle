# TinyASR saved-project rerun: host notification boundary blocks the result

**Unverified.** [Public standard Ubuntu 24.04 run 53094871607 / job 164414472256](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53094871607/job/164414472256) executed [1caa3235052efe2a1839066d4de75ecdce39f189](https://github.com/immoazzem/Studio-Subtitle/commit/1caa3235052efe2a1839066d4de75ecdce39f189) on `qa/tinyasr-vm-failure-host`. Product baseline `ce806c105ec622ccf80dca42595801b6d30629a0`, unchanged app tree `b7080decb47428da3ac9eac8d48ae784c11923ae`. One run, zero artifacts. No second attempt.

## What ran

The plain JVM run compiled the shipping C++ bridge and JNI against a scripted recognizer, loaded an Android libcore JSON parser, and compiled the app and three JUnit cases. A disposable tree substituted the pins for two neutral test files, not model weights. Host-only context, preferences, clock and file adapters allowed the real StudioStore to write and reopen projects on a temporary filesystem. These are not Android storage, foreground-service, process-death or Compose tests.

All three cases passed fixture setup and their pre-start assertions. They selected the Japanese engine, discovered and opened a saved audio project through the real StudioViewModel and checked its recovery WAV, project/track selection and starting cue status. In the populated cases the original edited cues and raw SRT are intentionally different. In the empty case neither track is present. Each then invoked the same `start()` called by the Transcribe again confirmation or the initial Transcribe action in MainActivity. No UI was rendered or tapped.

## Exact stop

JUnit XML: **3 executed; 3 failed; 0 errors; 0 skipped; 0 passed**. Each threw `java.lang.NullPointerException: setAction(...) must not be null` at `StudioBackgroundService.kt:166`, called by `StudioViewModel.runWork` (`StudioJobs.kt:366`) and `start` (`StudioJobs.kt:704`). The ordinary Android mock jar supplies default null instead of the fluent Intent result. The exception is on the calling thread, after worker launch in source order; the run does **not** establish how far the concurrent worker progressed. None reached its two-preview barrier assertion, final failed/successful publication assertions or fresh-ViewModel reopen. Do not use these results to infer subtitle loss or preservation on a phone.

The [prior cue delivery gate](tinyasr-cue-delivery-host-qa.md) remains a separate coordinator/JNI result. Next: first qualify an Android notification Intent adapter on this host in isolation (non-null fluent action, correct action and a recorded no-op foreground start), or use a supported Android runner. Then exercise the populated late failure, initially empty late failure and successful replacement control. Do not repeat this unchanged harness. These checks, even if green later on a host, would not establish crash atomicity between separate edited and raw file writes; real S24 behavior remains unverified.
