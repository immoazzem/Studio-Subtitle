# ARM64 neutral feature fixture preflight — 2026-12-23

Device smoke executable and Android NDK link remain verified at
21a5cfae00ff1fbe5b552f5d143565a6dcf874c6. This is QA input
preparation, not Android inference. Modified generator blob
e016abd3a99410968c2eed0275164b3f5d3a20e6 adds explicit
`--sidecars-only`: the default still verifies the full 3.09 GB model,
while precomputation can verify only all three pinned sidecars and the
existing neutral fixture/upstream sources; the result prints
WEIGHTS_NOT_VERIFIED. Before any inference, verify lengths and full
SHA-256 of all four model files against large_v2_contract.py.

Actual host test: original generator rejected absent model.bin. New
opt-in generated identical bytes twice from the SHA-256 verified
neutral 9-second Japanese FLEURS PCM, padded to 480000 samples and
passed through the same pinned Faster-Whisper feature extractor as the
previous host inference. Shape 1x80x3000, 960000 bytes, little-endian
float32. SHA-256:
d8e45c7203a3c994aa83d63f823a852f816deafedb6bdfacfd39b2b88c2a6d03.
Python 3.12, CTranslate2 4.8.3, tokenizers 0.21.4, NumPy 2.5.5.
Three pinned sidecar hashes and upstream code/fixture hashes verified.
Default suppression matches pinned host, 88 IDs.

Additional checks passed: default (no opt-in) rejected missing
model.bin, same-size corrupted config rejected with digest mismatch,
same-size corrupted fixture rejected with digest mismatch, existing
feature output not overwritten. Output archived privately (ZIP integrity
and feature digest verified) with license attribution/checksums and model
manifest; no weights or raw PCM in archive. Archive 258663 bytes,
SHA-256 a8949e41331594352780424121ea4db9b8826b2295f4513d9b3fd9e04e832be0.

Physical device preflight:
- Samsung Remote Test Lab documents RDB but a bookable S24 Ultra,
  OS/One UI, available storage and session duration are not public.
- Google Device Platform public catalog confirms e3q-34 and e3q-36
  Galaxy S24 Ultra streaming devices and Device Streaming API offers
  30 physical device minutes monthly per no-billing project.
  Auth, permission, quota, actual device availability and storage/transfer
  capacity must be verified before running; no card, paid plan or
  unauthorized upload.
  https://docs.cloud.google.com/developer-device-platform/device-run/device-catalog
  https://docs.cloud.google.com/developer-device-platform/device-streaming
  https://docs.cloud.google.com/developer-device-platform/device-streaming/ds-cli-api
- Asked MH for permission to set up a no-billing free session and send
  only QA binary/neutral fixture. No registration, reservation, upload
  or external testing has occurred. Do not use actual private media,
  credentials or app data. No Android or S24 Ultra inference yet.
