# Classic Faster debug-only project job QA (not a release)

This isolated source branch follows the verified raw JNI/FST1 checkpoint
`20cd6f1af9bcb9519cb3af53d85fb77731c32914`.
See [the native proof](FASTER-NATIVE-QA.md) for the earlier actual ARM64
model execution and Android build. No new multi-gigabyte model transfer.

- The debug media-project card is explicitly confirmed; normal preset and
  Balanced job are not changed. Existing selected source/cached WAV is used,
  otherwise the original fingerprint is rechecked before the existing media
  extraction pipeline runs. No trim; two minutes maximum. The native batch
  remains capped at eight windows, with a conservative available-memory floor.
- The existing shared large-v2 cache is required, not downloaded by this job;
  its complete exact SHA-256 manifest is verified under the native read lease
  before decoding if the input contains retained speech. The separate first
  detector and second official pinned ONNX candidate are each verified. The
  second detector is never prepared on silent or deferred raw hypotheses.
- Exact raw generated text token bytes and IDs, deferred IDs, and committed
  Japanese are stored privately per project (bounded FQA1 diagnostic), with
  atomic sync-and-replace and cancellation gates. Raw checkpoint precedes
  source-time silence/regroup; stage failure leaves an explicit pending raw
  checkpoint. Invalid UTF-8 is indicated without replacement characters.
  Prior saved cue/raw SRT/English tracks are untouched. The diagnostic is
  not an exportable subtitle or a regular preset.
- Native decoding can only observe cancellation at supported checkpoints; a
  running CT2 call need not return immediately. No physical handset
  performance, app runtime, signed APK, or update-installability assertion.
- The pinned WhisperJAV Japanese merge phases 2.5 and 6 remain unresolved:
  the exact pinned upstream invocation supplies wrong stable-ts merge API
  indices. Do not enable final export or pretend the isolated correct phases
  are the completed preset. Every diagnostic gate has subtitle export false.

Local host JVM verification: 5 packet/word/source gate tests, 3 history/
cancellation tests, 2 second-detector cache tests with the exact 2,204,103-byte
SHA-verified small ONNX fixture present: 10 passed. Hosted full Android CI passed on exact source `6e63192ce9fb4f7eaae314f70cff5d47bc2eef02`:
[run 51610234195 / job 159520400363](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51610234195/job/159520400363).
Logs show native C++ contract checks including exact 1,160-byte fixture
(three windows, 14 negative controls), SHA-256 OK on the exact small
ONNX detector, the Gradle test JVM picked up the fixture property,
`classic_faster_jni.cpp` actually compiled, and
`:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` completed
(BUILD SUCCESSFUL, 8m46s). The exact JNI allowlist with the separate
Faster FST1 symbol and 16 KiB ELF alignment passed, as did APK native
optimization, translator, WhisperSeg, and the exactly-one ARM64
Classic CT2 bridge/no bundled CT2 or Silero weights check.
No APK artifact published. This is actual native/Android build and
host regression evidence, not a device-run project workflow result.
