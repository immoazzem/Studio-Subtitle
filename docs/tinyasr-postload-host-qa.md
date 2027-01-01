# TinyASR: post-load cancellation, errors and ownership

**Passed: six host cases, zero failures, errors or skips.** [Public CI 53069505463 / job 164333454974](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53069505463/job/164333454974) tested [05cd8fcd862f25cf5d5462bc22357b9e06a15f22](https://github.com/immoazzem/Studio-Subtitle/commit/05cd8fcd862f25cf5d5462bc22357b9e06a15f22) on `qa/tinyasr-postload-host`, following [the unpack-control gate](tinyasr-unpack-controls-host-qa.md). Product baseline `ce806c105ec622ccf80dca42595801b6d30629a0`, app tree `b7080decb47428da3ac9eac8d48ae784c11923ae`. One standard Ubuntu job; Gradle 43 seconds; no artifact uploaded or shipping source changed.

The test invoked the actual Kotlin transcription coordinator, multi-window WAV reader, cancellation checks, native declarations, UTF-8 decoder and cleanup scopes. Only compressed/raw fixture sizes and digests changed in the disposable compiled Kotlin source. A **scripted, test-only host JNI library** stood in for recognition: it verified each PCM sample and recorded the calls/handles it received. This proves what the production coordinator calls and returns, not the internals of the production native library.

| Case | Observed outcome |
|---|---|
| Model open returns zero | Load error; neither close method called |
| Session creation returns zero | Start error; only the acquired model closed |
| Finish throws | Original finalization error; no subsequent drain; file closed before model |
| Final result has invalid UTF-8 | MalformedInputException; no callback, ready stage or return value |
| Job cancelled while final JNI next is still blocked | A latch witnessed cancellation before the same invalid bytes came back. The worker had not finished while blocked. After release, JobCancellationException won over decoding; no callback, ready stage or return value |
| No words returned | Ordinary completion returned an empty list and reported ready exactly as a successful control |

The four cases with a session verified all 32,017 source samples, including a 17-sample tail after the 32,000-sample first window. Each closed session then model exactly once. All six removed their own scratch directory and preserved the recovery WAV, both original compressed inputs and a separate job's marker. None published a recognized cue.

**Limits:** no UI button, ViewModel, persistent track save, genuine Japanese recognition, real weights, native decoder interruption, production native destructor behavior, Android or Galaxy S24 test. The cancellation result applies *after the pending native call returns*, not while a real native decoder is running. The separate [backup-save provider test](tinyasr-backup-save-runtime-preflight.md) remains blocked; it was not retried.
