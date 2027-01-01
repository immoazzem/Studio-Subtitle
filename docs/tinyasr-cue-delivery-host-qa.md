# TinyASR timed words through live preview and sidecar rendering

**Passed: 3/3 named JVM cases, zero failures, errors or skips.** [Standard public CI 53082558418 / job 164375470977](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53082558418/job/164375470977) ran [7d6bf381c10fb5c5c6403773f372aa8f91529375](https://github.com/immoazzem/Studio-Subtitle/commit/7d6bf381c10fb5c5c6403773f372aa8f91529375) on `qa/tinyasr-cue-delivery-host`. Gradle reported 57 seconds. No run artifacts. Product ce806c105ec622ccf80dca42595801b6d30629a0 / unchanged Git app tree b7080decb47428da3ac9eac8d48ae784c11923ae. Continues the [post-load gate](tinyasr-postload-host-qa.md).

The test invokes the production `StudioTinyAsr.transcribe` entry, Kotlin WAV reader, shipping C++ JNI adapter and handle/PCM/word bridge, JSON decoder, timestamp policy, live-transcript appender, raw SRT formatter and edited Export formatters. The C recognizer underneath the bridge is **scripted**; it checks Japanese/beam/threads, a supplementary-Unicode scratch path, and all 32,017 PCM samples across two pushes. It returns known word arrays, not speech recognition. Neutral files replace weights; in a disposable compile tree only their compressed/raw lengths and hashes are changed in product sources. Host JSON is Android libcore 10.0.0+r36, not a device API 35 environment.

| Scripted word stream | Observed |
|---|---|
| Empty array then valid Japanese, second push, final padded piece on finish | Three live callbacks matched the three completed cues at 120–730, 880–1120 and 1222–2002 ms. Joining preserved Japanese text and a four-byte character. The final 2.040-second native bound clipped to the 2.002-second WAV ceiling. Exact raw-formatted SRT, edited SRT and escaped VTT; all three ASS dialogue rows matched at centisecond precision. |
| Out-of-order final word after two valid live callbacks | Timeline error, no completed result, no ready stage. |
| Final word with a string in place of the boolean join flag after two valid callbacks | Schema error, no completed result, no ready stage. |

All three checked that source WAV and compressed model fixture bytes were unchanged and the job's scratch directory was cleared. This does **not** exercise ViewModel.start, transactional track publication, reopening an existing project, Android's file picker, actual saves/shares, real decoder accuracy, handset playback or S24 performance. No shipping change, model download, signed build or release.
