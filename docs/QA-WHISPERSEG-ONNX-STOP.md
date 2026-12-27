# ChronosJAV: Stop during a WhisperSeg detector run

**Branch:** `qa/whisperseg-onnx-stop`, based on the [verified ordinary Whisper checkpoint](https://github.com/immoazzem/Studio-Subtitle/commit/072f8752d43c1dfef904ded804492dc00133339b). This is a separate detector path. [Tested fix 4d474afd](https://github.com/immoazzem/Studio-Subtitle/commit/4d474afd98dfb140fd7ea10f0d27edc435cdc705) passed [public CI 52064294234, Android job 160984238301](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52064294234/job/160984238301) on its first attempt. No merge or release.

## What changed for the user

Previously, stopping a project while the ONNX detector was busy only cancelled the outer job. The detector could finish its entire inference before the worker discarded its result. Stop now signals the **current ONNX invocation** using its own [RunOptions](https://onnxruntime.ai/docs/api/java/ai/onnxruntime/OrtSession.RunOptions.html). The worker waits for native return, closes the result, tensors, options and session as applicable, and reports cancellation rather than a detector error. A short lifetime lock prevents a late cancellation callback from touching a closed options handle; it is not held during inference. Non-cancellation failures are not turned into a successful result.

Pause does **not** terminate, restart or pretend to suspend ONNX. The app stays at **Pausing…** during the native call. When the worker reaches the following checkpoint, it can say **Paused**. Resume then continues that job.

## Evidence from the ordinary project screen

The two clean-data Android API 35 x86_64 tests selected the ChronosJAV Anime-Whisper + WhisperSeg preset, opened a saved project, chose **Project tools → Transcribe again → Run again**, and used the **Pipeline** controls. A disposable catalog pinned a 541-byte, weight-free graph with the production tensor dimensions and a bounded, data-dependent ONNX Loop, plus a separate unused generator sentinel. The app processed one second of synthetic silence through the real features, verified file aliases and ONNX Runtime 1.32.0 CPU execution. The tests identified the worker inside the native `OrtSession.run` stack, and a passive observer recorded its real return or exception. It did not provide results, cancellation, delays or fake decoder responses.

| Journey | [Unfixed b9c10fdc, run 52063155819 / job 160980631541](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52063155819/job/160980631541) | Tested fix |
| --- | --- | --- |
| Stop while the detector is running | Native run returned **normally** after Stop; observed at 4,153 ms. | ORT signalled its termination flag at the Loop node; observed at **512 ms**. UI classified cancellation. |
| Pause during ONNX, then Stop while Pause is pending | Native run returned **normally** after Stop; observed at 4,272 ms. | The UI was **Pausing…**, not Paused, while the native frame was active. Stop terminated ONNX; observed at **50 ms**. UI classified cancellation. |
| Fresh run in the same app process after direct Stop | Not reached because the Stop assertion failed. | A fresh detector session completed normally. Pending Pause became Paused only after the graph returned; Resume did not re-run the graph. Its negative logits produced the expected no-lines message while prior work remained intact. |

Times include the test's UI tap and observation; they are individual emulator samples, not device latency guarantees. After both stops and the fresh normal run, the verified model descriptors were released, the temporary link directory was empty, the partial transcript was cleared, and recovery audio, raw Japanese, edited Japanese and the previous English track were byte-for-byte unchanged.

**Verification:** 2/2 Android journeys, 337 unmodified-catalog host tests (336 passed, one skipped, zero failures/errors), debug lint and debug app/instrumentation builds passed. The identical graph was used on red and green.

**Limits:** No trained WhisperSeg or generator weights, speech recognition quality, physical S24 Ultra, ARM64 runtime, model-loading cancellation, instant preemption of individual kernels, or interruption of other detectors, forced alignment, or the Qwen generator is established by this test. No APK was published, no signed release was created, and no user settings or permissions were changed.
