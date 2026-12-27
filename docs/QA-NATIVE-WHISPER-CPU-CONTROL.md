# Bounded QA: Pause and Stop during ordinary native Whisper recognition

**Branch only:** `qa/native-whisper-stop`. Tested source [5519627f](https://github.com/immoazzem/Studio-Subtitle/commit/5519627f2c7b9a926da5659cef02e38df84fd032), [green workflow, first attempt](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52054369392). Cumulative base: [storage-preflight proof fb72ae80](https://github.com/immoazzem/Studio-Subtitle/commit/fb72ae80e266d1f4156ed9360132f26aa2ce988a). No merge or release.

## What changed

The regular Turbo, Large and Kotoba recipes now pass the job control into the private session's ggml CPU backend, keep the upstream transcription settings and token extraction, and detach the callback and its data on return. The existing pause gate can park the polling worker. When it does, workers waiting at a graph barrier can sleep on the pool condition variable instead of consuming a core until resume/stop. Callback eligibility is captured before barrier arrival, while the graph plan is still live.

## What failed before

- [Original reproduction 38cd16d8, run 51998234931, Android job 160772040760](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51998234931/job/160772040760): Stop did not abort at the held compute boundary; after Pause another node ran while the UI still said **Pausing…**.
- [Callback-only red 8f3c3485, run 52000444227, Android job 160779185698](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52000444227/job/160779185698): Stop reached ggml but the acknowledged pause consumed **1,916** and **2,234** process-CPU ms in separate 2,200 ms background samples. There was also a test-oracle error: the second session handled three speech groups and closed after call 4, not after call 2. The final test follows the actual close, verifies each group's return and the legitimate no-lines result.

## Final Android evidence

[API 35 x86_64 job 160952589071](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52054369392/job/160952589071): **3/3** separate clean-data real-activity journeys. Ordinary saved project → Project tools → Transcribe again → Run again → Pipeline; real 2,357,952-byte FireRed VAD and the pinned upstream tensor-free 575,451-byte Whisper test file on the previously credited [nine-second FLEURS speech fixture](../tools/classic-fidelity-decoder-qa/FIDELITY-TINY-DECODER-QA.md). No substitute decoder response or trained ASR weights. QA-only file rendezvous allow user controls at a known completed multiple-worker compute boundary; they do not return an abort result or mock the recognition path.

| Journey | Observed result |
| --- | --- |
| Stop from running | At observed boundary 1, ggml set its actual aborted status and Whisper returned −6. Session/worker cleanup after releasing the test rendezvous: 143 ms. A fresh session in the same process subsequently completed 3 speech groups, 755 observed multiple-worker compute boundaries per group, status 0 for each. The actual backend callback and data were clear before each bind and after each return. The app reported no Japanese lines and kept the prior result; this is not evidence of recognition accuracy. |
| Pause → Android Home → return → Resume → Stop | Effective graph worker count was **2**, measured inside the running graph. While acknowledged paused with the app backgrounded, **95 process-CPU ms / 2,200 wall ms** (about 0.043 of one core). No second observed boundary or returned result until Resume. Resume reached boundary 2; Stop produced ggml abort and Whisper −6. Cleanup after rendezvous release: 53 ms. |
| Pause → Android Home → return → Stop without resuming | Two effective workers, **51 process-CPU ms / 2,200 wall ms** (about 0.023 of one core). Direct Stop at boundary 1 yielded ggml abort and Whisper −6; observed cleanup 132 ms from the direct Stop path. |

All three stops were reported as cancellation, not success. The prepared WAV, raw Japanese, edited Japanese and previous English track remained byte-for-byte unchanged. The live partial cleared, session close returned, both verified model descriptors were released, and no verified-input staging file remained.

Production-catalog host suite: **337 total, 336 passed, one skipped; zero failures/errors**. Debug lint and debug app/test builds passed. [ARM64 job 160952588830](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52054369392/job/160952588830) separately linked the production AArch64 JNI symbol without test probes.

## Scope

This is cooperative control at observed compute boundaries of the common recognition path. The actual device journey used the **Turbo catalog row with a tensor-free fixture**; trained Turbo, Large and Kotoba inference, later trained-model encoder/decoder interruptions, Android ARM64 execution, S24 Ultra thermal/power behavior, and recognition quality remain unverified. A long-running operation is not preempted mid-kernel. Pause is acknowledged when the polling worker parks; another worker may still finish its current operation before reaching the sleepable barrier. The short post-settle CPU samples measure the process, not watts, all-device idleness, or an instantaneous response guarantee. This result does not extend native intra-graph control to other engines or to model loading. No signed APK, merged release, account or permission changes, paid runner or private media.
