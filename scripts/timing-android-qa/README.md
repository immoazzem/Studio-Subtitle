# Disposable Android Whisper Small DTW smoke test

1. Make a disposable checkout of Studio Subtitle base `295b6c1ba19b4285b70ef16adc29ee394993190e`.
   Apply the **production timing candidate** to that checkout (not merely its JNI-only patch).
2. Copy this directory's shell scripts, Kotlin fixture and PCM bytes into
   `scripts/timing-android-qa/`. Install `timing-android-qa.yml` under `.github/workflows/`
   only on a disposable authorized branch, then dispatch manually. No test files belong in main.
3. Local alternative: with JDK 17, SDK API 35 + NDK 27.2 + CMake 3.22.1, and a booted API 35 x86_64
   emulator with 6 GiB RAM, invoke the two shell scripts from that checkout.

Tests production speech JNI plus the production Kotlin mapper, not release ARM64 packaging,
foreground cancellation latency, the options UI or native translation. Uses `-PskipNative`
and supplies only the separately built x86_64 speech JNI to the debug APK. No user media.

`neutral-ja.f32` is Google FLEURS Japanese `ja_jp` validation row 0
([Google FLEURS dataset](https://huggingface.co/datasets/google/fleurs), [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/)),
converted to 16 kHz mono float32 little-endian PCM by the native test agent. The production
Whisper Small model is fetched at the pinned revision and verified for both bytes and SHA-256.
Two onset records should be near 196cs / 574cs (±12cs to allow CPU/kernel variance); both must
have usable speech flags. The first onset moves an offset cue's start; the earlier VAD end and
generator text must remain exact. A malformed native result must leave the cue unchanged.
