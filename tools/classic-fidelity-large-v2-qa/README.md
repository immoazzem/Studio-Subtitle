# Classic Fidelity: preparing the large-v2 graph bundle

This QA branch addresses a concrete blocker: the previous Tiny loader accepts only small, self-contained graphs and changes each temporary filename. A larger ONNX graph may refer to weights by a **relative filename and 64-bit offset**. Copying just the graph, renaming its sidecar, or truncating an offset to a signed 32-bit integer gives the runtime the wrong parameter data.

**No large-v2 file is downloaded, shipped, trusted by the app, or run here.** The signed app, Tiny action, production preset, saved tracks and export permissions are unchanged.

## Target checked against the publisher

- Reference: [OpenAI Whisper source, pinned](https://github.com/openai/whisper/blob/5f86d1d86363843179951550570367b37c5d6f78/whisper/__init__.py) and [OpenAI large-v2 config, pinned](https://huggingface.co/openai/whisper-large-v2/blob/ae4642769ce2ad8fc292556ccea8e901f1530655/config.json).
- The source lists the official checkpoint and the **named** alignment mask. On the publisher's model URL the source tool requires HTTP 206 and exactly bytes 0–16,383 of the 3,086,999,982-byte checkpoint. It reads the ZIP member header and primitive dimension fields only, through an opcode whitelist; it does not unpickle or read tensor data. If a server ignores the range, the check stops before reading the body.
- The header and separate pinned config agree: 80 mel bins; audio/text width 1,280, 20 heads and 32 layers each, 1,500 audio positions, 448 text positions and 51,865 vocabulary entries. The named mask decodes to 23 specific layer/head pairs, not Tiny's six. A partial read **cannot** authenticate all checkpoint bytes. For an existing authorized local file, the optional full-file check compares its streaming digest with the pinned official model catalogue.

## How to use the host-side preparation check

Requires Python 3.12 and ONNX 1.20.1 (the regression environment additionally uses ONNX Runtime 1.32.0). The inspector never calls inference on submitted bundles. Use a private, quiescent export directory. Keep the inventory outside it.

```sh
cd tools/classic-fidelity-large-v2-qa
python official_source.py
# Optional when a complete verified-origin checkpoint is already present:
python official_source.py --local-checkpoint /path/to/large-v2.pt
python target_bundle.py inspect /path/to/prepared-graphs /path/to/new-candidate.json
python target_bundle.py verify /path/to/prepared-graphs /path/to/saved-candidate.json
```

The proposed CPU QA ABI is three standard opset-17 metadata graphs. `encoder.onnx` maps float32 mel [1,80,3000] to float32 features [1,1500,1280]. `decoder.onnx` accepts int64 tokens [1,prefix] plus those features and emits float32 logits [1,prefix,51865]. `alignment.onnx` accepts the same inputs and emits float32 qk [23,prefix,1500]. These checks describe the boundary, **not** a mixed-precision guarantee.

The inspector reads only bounded metadata into memory, examines external tensors in initializers, node attributes and subgraphs, and requires each reference to declare an explicit basename, byte offset and length consistent with its type, shape and regular sidecar file. It rejects missing, extra, nested, symlinked or changed files and mismatched shapes. Shared sidecars count once. The candidate inventory contains each file's byte size and streaming digest; matching that inventory only detects a change relative to **that inventory**. Matching shapes and locally computed digests prove neither that the weights were derived from the official model nor numerical parity. No candidate inventory is accepted as a production trust anchor.

## Android-side file set

`FidelityBundleStage` is a debug-only primitive. Its caller supplies independently pinned file names, sizes and digests. It checks aggregate destination storage (file bytes plus a 64 MiB reserve, with periodic rechecks), streams to private, separate inodes, verifies the entire set and keeps the original basenames until the runtime callback closes its sessions. An exclusive lock prevents overlap. On failure, cancellation or the next entry following an interrupted process, it removes its own incomplete set. It does not unpack arbitrary archives or move source files. Disk capacity is not an estimate of native RAM, and staging can require a second full copy.

## Reproducible evidence and limits

- [Expected pre-fix failure](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51771726092/job/160050428673) at [1ec94021](https://github.com/immoazzem/Studio-Subtitle/commit/1ec940218111577cba3041c5aeb00a643fca0494): the runtime callback could not receive a verified file set.
- [Candidate dc78227e](https://github.com/immoazzem/Studio-Subtitle/commit/dc78227e0ad57a227500149b814aa106309d262e), [host source, bundle and staging job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51772046228/job/160051479391): eight Java staging cases, seven ONNX bundle cases and two bounded-header parser tests. The independent publisher requests also passed. A synthetic ONNX Add graph read its one float at byte offset 2,147,487,744 from a 2,147,487,748-byte sparse sidecar. The CPU runtime returned exactly 7 for 2 + 5. Sparse zero padding is not a 2 GiB trained model.
- [Android emulator job on the same candidate](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51772046228/job/160051478913): API 35, x86_64, normal 192 MiB managed heap. The real Android staging primitive **copied and hashed the entire logical 2,147,487,748-byte sidecar** into a private named set. The test overwrote the scalar in the *source* after verification. Android ONNX Runtime 1.32.0 opened the staged graph by file path, resolved its relative sidecar at byte 2,147,487,744, and still returned exactly 7. The stage was gone after closing the session. One instrumented test passed (29.453 s for the test, not an ASR speed). Android host-unit suite: 311 discovered, 310 passed, one skipped; lint and debug/test APK assembly passed. The synthetic probe was supplied to the test APK only; no graph or model was added to the app APK.
- [Whole run 51772046228](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51772046228): both jobs succeeded. No neural-network weights were used. This is proof of a storage/runtime **file-format boundary**, not evidence of model memory consumption, large-v2 accuracy or speed, ARM64 Android execution, or readiness to install.

## What still blocks the actual preset

Obtain an existing authorized exact OpenAI large-v2 checkpoint on durable storage (the Faster preset's CT2 cache is not a substitute). Verify its full digest, export the three actual named-alignment graphs under a pinned reproducible conversion, and independently bind every emitted file to that export before adding any trusted profile to the app. Confirm the encoder, decoder **and** selected-head alignment outputs against the upstream model. Then measure real native memory/space and run an end-to-end ARM64 Android job before enabling the preset. No QA branch, filename, or hand-edited inventory bypasses these gates.
