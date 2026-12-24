# Hosted Linux ARM64 actual long native QA — 24 December 2026

Run [51572388353](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51572388353), job [159394000724](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51572388353/job/159394000724), tested code/workflow commit `331f8d7e84b30d405c6147a85a5985002121ab7e`, completed SUCCESS. Standard free public runner `ubuntu-24.04-arm` ([GitHub runner reference](https://docs.github.com/en/actions/reference/runners/github-hosted-runners)), no larger paid runner, budget/cache changes, asset upload, main merge or release.

## Verified native architecture and model

Observed `uname -m` = `aarch64`, 15,180,218,368 available RAM bytes, 112,791,711,744 available disk bytes. The official CT2 4.8.3 cp312 Linux AArch64 wheel SHA256 `1b9ff80ed67ce7974cb0eafdf7ad79407678b5bea70db934c0d20aaa9db57964`; extracted ELF library SHA256 `4794f77eb2b98a81628f58706ed0b173118ab9b804e28e2110023007c5ba5f87`. Both wheel and native library verified, both CT2 and the newly compiled JNI ELF reported Machine AArch64, exactly eleven JNI exports matched. Pinned CT2 headers and Kotlin 2.0.21 toolchain as in x64 run.

The same branch's exact-model cache hit and restored before inference, no 3 GB model re-download or new save. All four files SHA256 checked (model.bin 3,086,912,962 bytes, pinned hash bf2a9746382e1aa7ffff6b3a0d137ed9edbd9670c3b87e5d35f5e85e70d0333a). Cache eviction is possible; continue to verify hashes on each restore.

## Actual inference result

Neutral licensed FLEURS 9s source repeated in 41s original / 39s compact fixture. One genuinely loaded ARM64 CPU model session:

| Window | Input frames | Accepted IDs | Pending | Independent next seek | Terminal |
| --- | ---: | ---: | ---: | ---: | --- |
| 1 | 3000 | 41 | 0 | 868 | no |
| 2 | 3000 | 41 | 0 | 1868 | no |
| 3 | 2032 | 43 | 0 | 3900 | yes |

Result COMPLETE, 3 windows, 125 committed tokens, 3900/3900 consumed frames, 5 cues. Actual SRT SHA256 `1a9881c113e814e2ac88b5c35f0ed6e6905113435173dedcba23507833e493e4`, byte-identical to independent pinned Faster-Whisper processing oracle applied to actual ARM64 captures. Cue bounds in ms: [1680,8680], [11660,17140], [17140,18680], [21660,27120], [27120,29040]. Wall clock 51.23s, peak RSS 3,117,684 KiB (~2.97 GiB), process exit 0.

## Limitations and next gate

The Linux x64 hosted capture differed (137 committed tokens and distinct cue boundaries); equal architecture-independent postprocessing is verified on each actual capture, not equal upstream acoustic token generation across architectures. The last cue ends 29.04s despite 41s original audio: consumed-frame coverage is **not** proof of complete recognition of spoken dialogue. This is a hosted Linux AArch64 CPU/Wheel test, **not Android/JNI-on-device, a Samsung performance measurement or a signed update**. The separate integrated Android debug compile/unit/lint/assembly already passed [51568561194](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51568561194); next remains authorized actual handset ARM64 runtime and acoustic coverage, native app export, and matching installed signer. Hosted ARM64 nested KVM support remains unverified/unavailable per [runner-image issue](https://github.com/actions/runner-images/issues/14062); do not equate this with the Android emulator.
