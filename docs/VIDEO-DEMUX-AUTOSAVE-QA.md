# Video audio autosave: Android QA

This verifies the **public WAV**, not just the private file used by speech recognition. It is a QA-branch result, not a release or a Samsung-device test.

| Evidence | Result |
| --- | --- |
| Cumulative base | [9daea7c](https://github.com/immoazzem/Studio-Subtitle/commit/9daea7cf6a1cdacf880712f9627dece0ae0a4d17) |
| Regression before the fix | [aa2f9ff](https://github.com/immoazzem/Studio-Subtitle/commit/aa2f9ff95cd677093f0527b92d155fa492700377), [run 51785627478 / job 160094972709](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51785627478/job/160094972709): the video was decoded into a valid private WAV, but the public Music query found **0 instead of 1**. |
| Tested implementation | [a6e9bef](https://github.com/immoazzem/Studio-Subtitle/commit/a6e9befa0030c0bf2aa62657e1a00eaa25fbf3e0), [run 51786342996 / job 160097237794](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51786342996/job/160097237794): all **8 instrumented scenarios passed**. Host suite: **310 passed, 1 skipped**, 0 errors or failures. Android lint, app and instrumentation builds passed. |

## What was exercised

- A one-second generated silent MP4 went through Android's real track picker inside the app, MediaExtractor, MediaCodec and scoped MediaStore on an Android 15/API 35 x86_64 emulator. The test supplies the URI at the system picker return boundary; it does not drive Android's system Files UI, nor does it install any speech model.
- Normal **Video → Subtitles** publishes the WAV before reporting a missing speech model. The public bytes match the recovery WAV. Retrying and choosing **Extract Audio** for the same file revision and track reuse the same MediaStore row.
- **Extract and save WAV** works with no model installed. The test checks that a multi-dot, non-Latin input keeps its base name: `Quiet.Film.日本語.mp4` → `Quiet.Film.日本語.wav`.
- Across forced app stops and relaunches, cancelling Delete keeps the file; confirming Delete removes only that export. The original input and private recovery bytes stay intact. A later transcription attempt does not undo the deletion. **Save WAV** restores the public copy without rewriting cached audio or starting transcription.
- The editor's **Project tools** can delete and restore the public copy without changing raw, edited or translated subtitle tracks.
- One test seeds the exact on-disk state of an interrupted public write (a pending MediaStore row, a recorded URI and three incomplete bytes). After a fresh process opens the saved project, it replaces that pending row with one complete WAV, leaving the original unchanged. This is a recovery-state test, not a power-loss timing claim.
- **Audio → Subtitles** still prepares a private checkpoint without publishing an extra audio file.

No broad storage access, signing material, real user media, model downloads, release tag or deployment were used. Android 9 retains its explicit destination picker; this run did not test API 28, a physical S24 Ultra, or install-over signing.
