# Offline checkpoint-to-ONNX conversion QA

**Status:** source conversion and independent rebuild verified on a small deterministic synthetic checkpoint of the pinned Whisper architecture. No production model is accepted by this QA. Nothing here enables a preset, signs an APK, or publishes weights.

## What changed

The prior [preparation check](README.md) could inventory a directory of finished graphs. Its inventory could not show where the weights came from. The new `convert_checkpoint.py` derives encoder, full-prefix decoder and selected cross-attention alignment graphs directly from a local checkpoint. It does not accept three prebuilt graphs as conversion evidence.

- For `tiny` and `large-v2`, the full file size and streaming digest must match the [pinned publisher catalogue](https://github.com/openai/whisper/blob/5f86d1d86363843179951550570367b37c5d6f78/whisper/__init__.py) **before** the weights-only load. A caller cannot override a publisher checksum or promote a test fixture by renaming it. The same open file is checked for change through the read. The exact ten dimensions must agree, the state dictionary must load strictly, and the named alignment head set must match (six for Tiny, 23 for large-v2). The separate `qa-synthetic` profile allows only one small fixed shape, two synthetic test heads and an explicitly supplied fixture checksum; it is never an official model.
- Only the pinned Whisper package files materialized from its Git commit are loaded. CPU FP32 PyTorch traces graph topology with parameter export and constant folding disabled. Each remaining parameter input must resolve to a real named tensor of the required type and shape. The tensors are streamed into a single external `weights.bin`; encoder, decoder and alignment keep stable ONNX basenames. Two graphs can share a byte range **only** if they refer to the very same source tensor object and shape/type/size. No single multi-gigabyte weight protobuf is required. This is not a measured bound on host RAM.
- `provenance.json` binds the actual checkpoint, named heads, source revision, recipe and ABI validator, runtime information, and every emitted graph and sidecar. `verify` builds again in an independent directory using the original checked checkpoint, compares the provenance, and checks the submitted files against the fresh build. Editing the sidecar and re-hashing it into a replacement manifest does not pass. This report is QA provenance, not a signature or a production trust root.

## Using the entry point

Use a private Linux worker with an **empty network namespace** (loopback only), Python 3.12, pinned OpenAI Whisper Git objects, and the CPU packages from the [branch workflow](../../../.github/workflows/classic-fidelity-checkpoint-conversion.yml). The workflow fetches source/dependencies *before* isolation, never a model. Fail closed instead of relaxing the network check if the environment cannot supply the namespace. The runtime version/architecture is recorded; byte stability has been proven across fresh processes on one pinned CI environment, not arbitrarily across toolchains or machines.

Inside that isolated worker, with an existing authorized exact checkpoint only:

```sh
python tools/classic-fidelity-large-v2-qa/convert_checkpoint.py build \
  --profile large-v2 --source /work/openai-whisper --checkpoint /models/large-v2.pt \
  --output /work/new-bundle
python tools/classic-fidelity-large-v2-qa/convert_checkpoint.py verify \
  --profile large-v2 --source /work/openai-whisper --checkpoint /models/large-v2.pt \
  --output /work/new-bundle
```

The build destination must not exist. The worker needs room both to hold the output and to rebuild it for verification. Outputs stay local; the test workflow neither uploads them nor changes the installed app.

## Independent evidence

- [Pre-conversion red](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51778428539/job/160071939813): no offline authenticated conversion entry existed.
- [Shared-weight red](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51779102224/job/160074089514): six conversion checks passed but the seventh caught alignment reserializing the decoder parameters into a separate file.
- [Final tested source 5c681bf7](https://github.com/immoazzem/Studio-Subtitle/commit/5c681bf7832d8607f2e5b1f3596ce021c99a9e7c) on `qa/classic-fidelity-checkpoint-conversion`; [free Linux CI 51779329180, job 160074838011](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51779329180/job/160074838011). All model/runtime checks ran in a kernel network namespace containing only loopback. Seven source-conversion tests, seven existing bundle tests and two header-parser tests passed.
- The fixture uses random seeded weights, four mel bands, width 12, two layers and vocabulary size 40. Three distinct generated mel inputs (not speech or copyrighted audio) and token prefixes of lengths 1, 5 and 11 exercise dynamic axes and all three exported graphs. ORT's encoder features feed its two downstream graphs. Independent eager publisher modules and direct per-layer cross-attention observations provide the reference, not graph outputs. Maximum absolute differences on this run: encoder **5.97e-7**, decoder **1.91e-6**, selected-head alignment **7.16e-7**. A second CLI process reproduced every graph and external parameter byte. The altered-and-rehashed sidecar, wrong-length model, fake exact-size Tiny file, and attempts to override official identity were rejected.
- The fixture's **57,072** bytes of parameter references occupy **40,704** unique bytes on disk, saving **16,368** bytes of duplicate learned parameters. Every alignment initializer references the same span as its decoder counterpart. These are fixture counts, not large-v2 size estimates.

## What has not been proved

No existing authorized official large-v2 checkpoint was identified for this pass; the known Faster cache is a different CT2 model format. No new multi-gigabyte weights were downloaded. Neither a complete official large-v2 conversion nor numerical agreement, resource use or transcription for those weights has been measured. This is not a new Android run: the previous [Android 64-bit sidecar test](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51772046228/job/160051478913) used synthetic scalar data on x86_64. A real large-v2 preset still needs the exact checkpoint on durable storage, independent whole-model output/evidence checks, Android ARM64 memory/timing and a signed update path. No model artifacts or signing material belong in public CI.
