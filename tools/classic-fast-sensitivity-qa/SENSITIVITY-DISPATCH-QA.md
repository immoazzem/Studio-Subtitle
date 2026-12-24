# Separate sensitivity-aware JNI and scene-local raw QA dispatch

Isolated child of native sensitivity actual proof
[`b7b221f96019672ab47e2a24bf9ff9e2f69fe11a`](../classic-fast-sensitivity-qa/NATIVE-SENSITIVITY-QA.md).
Prior actual cached large-v2 ARM64 comparison passed all **7 batches,
10 windows, 1,030 generated IDs and 12,713 DTW pairs** for all three
native Stable-TS profiles; exact Fast aggressive scenes #0/#2,
middle silent scene zero decoder input. This change only exposes that
verified native generation through a **separate internal QA JNI path**,
not the normal app or existing project cards. No new ASR weight transfer.

- Existing `StudioClassicFasterNative.nativeDecodeAligned` JNI body and
  Kotlin `decodeVerified` route remain unchanged, as do all existing
  Balanced / Faster job bodies and Fast input-only UI. New
  `nativeDecodeAlignedSensitivity` has an explicit strict wire mapping:
  0 balanced, 1 conservative, 2 aggressive. Other codes fail before CT2
  model construction, never substitute balanced. C++ ABI previous
  symbols remain; one separate sensitivity symbol added to the exact
  linker and build verifier allowlists.
- `decodeSensitivityVerified` reuses exact verified model cache
  manifest and mutation/read lease; checks PCM/packet/cancellation
  using the same previous whole raw FST1 boundary. It returns
  `SensitivityRawQa` carrying the actual selected sensitivity, not a
  mislabeled result. No download, fallback weights, precision or
  alternative profile. Entire native session drains and closes.
- `StudioClassicFastPlan.decodeRawSensitivityQa` is an internal QA
  route with exhaustive mapping of selected Fast sensitivity,
  independent fresh compacted windows; each nonempty scene gets its
  own invocation, silent scenes skipped, raw result retains exact
  rounded original offset and actual profile. No implicit whole-
  recording Faster or sequential Balanced dispatch. Old
  `decodeRawQa` / `runBalancedOnly` preserved as legacy experimental
  route. New per-scene result always `subtitleExportAllowed=false`.
  Cancellation between scenes returns no partial result.
- No current UI button invokes the new route; normal source restoration,
  scene-local stable-ts silence threshold, regroup, cross-scene SRT
  stitching, raw Fast history, and Japanese phases 2.5/6 are still
  unresolved. No default preset, user handset inference, signed APK,
  main merge, release or published subtitles.
  
## Verification

Test-first negative control: two expected Kotlin failures on
unconditional balanced substitution (conservative and aggressive);
two expected C++ failures on wrong integer mapping/invalid wire ID.
Local final JVM **9 passed** (3 new + 6 prior Fast input), covering all profiles, silent scene skips, independent compacted origin, mandatory cache validation and cancellation. Local native **26 transport/wire checks** passed. Local standalone JNI header syntax compile could not run because this host has a JRE without JNI headers; the actual Android NDK cross-compile/ABI check below remains mandatory. Android full compile/lint/assembly **passed** on exact content/source `271c85e0b8ad15b268b0d8ac2ef210c4bcf451dd` [run 51625113233/job 159570376642](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51625113233/job/159570376642). Hosted strict wire/native and prior transport regressions passed; native NDK actually compiled `classic_faster_jni.cpp`; exact 16 KiB LOAD and JNI export allowlist including new explicit sensitivity symbol passed. `:app:testDebugUnitTest :app:assembleDebug :app:lintDebug` BUILD SUCCESSFUL (8m37s); translator/WhisperSeg/native verifier and exactly one ARM64 Classic CT2 bridge, no ASR/Silero weights. No APK artifact published. The only intervening commit `4dfb8d0a48da3ccb7122d2787980a89d6fe9bc19` restored original executable permission 100755 on CT2 build script, no content/source modification; the tested Gradle build invokes it explicitly with bash.
Do not claim actual Android JNI inference; the earlier actual native
ARM64 proof was the separate cache-only host run and the generation
code is unchanged in this wrapper stage.
