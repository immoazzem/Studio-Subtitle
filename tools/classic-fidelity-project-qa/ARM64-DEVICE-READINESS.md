# Classic Fidelity: ARM64 Android readiness, not an inference result

The most recent real Android run of the [94.5-second held-out project](ANDROID-HELDOUT-QA.md) is still **x86_64 Android API 35** compared with independently regenerated **Linux ARM64** results. A packaged ARM64 library, a Linux ARM64 reference, or a green host survey is not an ARM64 Android inference run.

## Free runner capability survey

[Probe source 3b3753a6](https://github.com/immoazzem/Studio-Subtitle/commit/3b3753a6fa18e60c626fd86abb58b514aa3964d6), [public Actions run 51763493446](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51763493446). No model, system image, account, lab session or billable runner is provisioned by the survey. It inspects the installed API 35 Google APIs ARM64 image, SDK/emulator tools, free disk and RAM. Availability in the remote SDK catalog is not treated as installation. An existing accelerator is checked without enabling one. The measured free resources are snapshots, not model memory requirements.

- [Standard Ubuntu ARM job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51763493446/job/160023922910): real `aarch64`, 15,941 MiB RAM, 108,464 MiB free disk, **no /dev/kvm**, no Android SDK, emulator, adb or installed ARM64 guest image. No accelerated ARM64 Android run was possible on this host as provisioned.
- [Standard macOS 15 ARM job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51763493446/job/160023923297): check the job's actual capability record; queueing does not verify or rule out guest execution. [GitHub's runner reference](https://docs.github.com/en/actions/reference/runners/github-hosted-runners) describes its ARM macOS virtualization limit. [Android's requirements](https://developer.android.com/studio/run/emulator-acceleration) distinguish a matching guest/host CPU with a working accelerator from software emulation.

## Storage failure fixed on the actual Tiny debug loader

[Candidate 3335a294](https://github.com/immoazzem/Studio-Subtitle/commit/3335a2946862a0aeef2e1c2f623a5bbaf18b4878) · [expected red on 975eac6f](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51763705277/job/160024586052) · [green job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51763824506/job/160024972546).

- Previously the private copy started without checking whether it would leave the device any working space. Four new tests failed on the original behavior with an inert measurement seam; two existing isolation/cancellation tests remained green.
- Before making each staging file, the loader now checks its **destination filesystem** for the graph's remaining bytes plus a 64 MiB reserve. It checks again after each 8 MiB of copying while more data remains, and immediately before opening the verified file. A missing reading or insufficient space fails closed. The check is advisory, not an OS reservation: I/O errors still abort and clean up. An earlier graph can still occupy space after unlink while its session is open, so free space is measured again for the next graph.
- Six storage regressions and two original streamed-file regressions passed on the JVM, plus two entry-contract and eight differential-sensitivity checks in Python. Cases include 1-byte shortage, an unknown free-space reading, a competing writer during staging, a last-moment loss, an exact fit, and overflow-safe arithmetic above 2 GiB. A sparse input with a logical size of 2 GiB + 17 bytes was rejected by the unchanged Tiny size cap **before any model data was read, copied, or loaded**. Synthetic tests use a prior-diagnostic sentinel, not private handset data. No model was bundled, fetched or executed in this storage job.

## Next evidence required

1. Use a genuinely available dedicated ARM64 Android guest or explicitly approved free physical lab. Verify Android build/ABI, app ABI, and actual loaded native libraries, not just the host architecture. Repeat the unchanged Tiny project action, cancellation/track-preservation checks, and exact independent comparison for the 94.5-second reference. A handset measurement is separate even if a native ARM64 virtual guest passes.
2. Evaluate the actual target large-v2 artifacts separately. Size arithmetic is **not** permission to load larger models: the Tiny graph digests, tensor shapes, and existing size caps remain pinned. Before allowing any new profile, pin each target artifact and sidecar if applicable, account for overlapping mappings and native memory peak, and check the budget against measurements from a real supported device. Don't reuse Tiny's reserve as a RAM estimate.
3. Normal Fidelity export, app signing, and release are unchanged. No user reinstall is requested.
