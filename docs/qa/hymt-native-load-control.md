# Pause and Stop while opening Studio’s offline English translator

**Result:** On the isolated `qa/hymt-native-load-control` branch, the ordinary saved-project **Update English** action now honors Pause and Stop while llama.cpp processes the model’s tensors. Native inference already honored controls at prompt-batch and generated-token boundaries; it was not the source of this defect. No model download, signing, artifact publication, merge, or release was performed in this change.

## Reproduction

Base: [a9cf9550](https://github.com/immoazzem/Studio-Subtitle/commit/a9cf95508be788202d5e1d4487f8b45bd9812149). [Test-only commit 21da4d55](https://github.com/immoazzem/Studio-Subtitle/commit/21da4d554db77c0fe68b1866bf45ddb9a6ea4825) keeps the application, native loader and decoder logic unchanged. A disposable emulator build substitutes only the descriptor of a generated, untrained one-layer Hunyuan Dense GGUF (14 F32 tensors, 304,064 bytes; SHA-256 `e6ee92bb946a77867aed518a3d6a1af57eb09f9c99deca314eb9ed1473e665f1`). Its embeddings and output layer are deliberately constructed so the actual CPU decoder emits the letter **A** followed by EOS. This is a control fixture, not a translation-quality test.

The test opens a saved subtitle-only project from Home, taps **Update English**, and uses the visible job controls. There is a raw Japanese file, an edited Japanese cue and a distinct, previously saved English track. A second, non-Japanese cue must pass through verbatim. The real verified-FD pathway checks the fixture’s exact bytes and digest. Test-only observation points are placed *after* an actual tensor has been mapped/copied or a CPU decode has completed. A rendezvous lets the test issue a UI request before the next step; it never sets cancellation, supplies a tensor, fabricates output or implements the application’s checkpoint.

[Red run 52102259972, Android job 161105723858](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52102259972/job/161105723858): the uninterrupted CPU decode and the existing in-decode Pause/Resume/Stop and retry tests both passed. All three native-open intervention cases failed: the loader crossed a second genuine tensor boundary (67,072 cumulative logical tensor bytes) after the request. One pause was still *Pausing…*; another was observed as paused only after the targeted tensor boundary had already been crossed. The loader had been given no application progress callback.

## Fix and device evidence

[Product/tested commit c01ce8cf](https://github.com/immoazzem/Studio-Subtitle/commit/c01ce8cf2246e0d2782a0e337e6d97d1496a5b31) changes two files only. The verified model open now passes the same per-job control as decoding into the [pinned loader’s synchronous per-tensor progress hook](https://github.com/ggml-org/llama.cpp/blob/08c00f2becc85024ef5cb4d705e402bf9a65b0a0/src/llama-model-loader.cpp#L1869-L1881). Pause parks the loading caller; Stop asks the loader to unwind. A stopped load is reported as cancellation, without marking a valid install damaged. The callback state remains owned by its session, but its JNI references are cleared before native open returns. Kotlin also rechecks the job inside the cleanup guard for a successfully returned handle. The inference recipe, prompt, token sampler, model catalog, verified file descriptor and English publication rules remain unchanged.

[Green run 52103158452, Android job 161108600731](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52103158452/job/161108600731): **5/5 device tests passed** on API 35 x86_64 (192 MiB Java heap). The unmodified-catalog host suite reported **336 passed, 1 skipped**, no failures/errors. Debug lint and the debug app and instrumentation builds succeeded.

| Device journey | Observed outcome |
| --- | --- |
| Uninterrupted | Real neutral graph emitted A then EOS. `Platform 4`, cue order, original labels, milliseconds and both Japanese representations were unchanged. |
| Stop during model open → retry | After 66,816 logical tensor bytes, Stop returned a null native model before the second boundary. No context or decoder was created. Reopening the same project’s translator produced the original control output. |
| Pause → Home → return → Resume | The next tensor did not advance while paused. Background process used **298 ms CPU / 2,001 ms wall**. The same native call continued from 66,816 to 67,072 logical tensor bytes and completed normal inference. |
| Stop while already paused | Unwound the model open without Resume, another tensor, a context, or a partial English result. |
| Pause during prompt decoding → Resume → Stop after a generated token → retry | The already-existing controls worked inside an actual decoder call at its batch/token boundaries. The next run generated the same result. |

All stopped runs preserved raw Japanese, editable Japanese and prior English **byte-for-byte**, left the fixture verified, and closed its file descriptors. [ARM64 job 161108600535](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52103158452/job/161108600535) independently cross-compiled the production translator without any QA probes and checked the verified-open, translate and close JNI exports. That binary was not executed on an ARM64 device.

## Limits

Tensor progress counts logical model bytes handled by the loader, not guaranteed physical disk reads: its mmap path can assign existing pages. A single tensor operation, a system mmap/prefetch, vocabulary/header parsing, context initialization, or a running decode kernel is not interruptible by this change. No absolute latency, battery or thermal guarantee is claimed. The tiny model proves this code path and control handling, **not** trained-model output, full-size load latency, or Galaxy S24 Ultra behavior. [Older genuine-weight Android verification](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51949509150/job/160618036332) validated offline translation before this fix; it did not exercise load interruption, and the 1.13 GB weights were not fetched again. The next device check is cold-open interruption and latency on an S24 Ultra using an already-installed verified Hy-MT2 model.
