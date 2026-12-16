# Disposable Classic long Android ART trial (not an APK)

No workflow is enabled by this overlay. Run only on an authorized private disposable x86_64 Android 35 emulator, already booted with KVM and the explicit AVD-home plus 7800 MiB disk preflight from the earlier Classic ART QA (successful run 49730907054, commit 01dd5115cc319bd027660a73f8174894aa9998aa). Android 35 x86_64, NDK r27c, CMake 3.22.1, Build Tools 35.0.0, Kotlin CLI and stdlib 2.0.21, JDK 17. This is ART/Bionic/Android-ORT telemetry, not APK/Activity/service/SAF or ARM device coverage.

Materialize a flat disposable overlay of the exact named Git blobs in overlay.sha1. They come from the previously verified speech map 4cde5442, Mel 0d3e51a0, seek 0ab21c2c, native session 3882959c, Silero frames/manifest/spans 179c7f01, trial transport 73dfb6a4, Android CPU ORT 292da936, JNI registry 56cd4569, and unchanged production candidate 2920273. The local private checkpoint has an assembled overlay; no app source files on main should be copied into test storage without those exact Git hash checks.

Prepare pinned patched CT2 v4.8.3 using main's existing scripts/prepare-classic-ct2.sh, then initialize the pinned x86-only cpu_features submodule (commit 8a494eb1e158ec2050e5f699a504fbc9b896a43b); the already-verified ARM build did not need it. Use a fresh file system work folder. Preload exact model files and licensed neutral PCM from payload.sha256. Tiny is the pinned Systran model; Silero is the pinned Faster-Whisper model; the neutral Japanese row is FLEURS ja_jp validation row 0, CC BY 4.0. No fixture or model is committed here. ORT AAR and Kotlin stdlib SHA-256 checked before use. Then run:

```sh
ANDROID_HOME=... ANDROID_SERIAL=emulator-5554 KOTLIN_STDLIB_JAR=... \
  bash run-art.sh OVERLAY PRELOADED_PAYLOAD PATCHED_CT2 onnxruntime-android-1.32.0.aar NEW_WORK
```

The runner never downloads models or writes subtitles. The probe synthesizes the host's reproducible 93-second repeated neutral timeline from the licensed clip and silence, verifies actual pinned Android Silero yields the known eight spans and 944,128 compressed samples, persists only temporary PCM, asks the real CT2 JNI for multiple measured windows, maps endpoints to the original timeline, reports PSS (KiB) and counts, and tests native cancellation without publishing. The expected output sentinel is CT2_CLASSIC_LONG_ANDROID_ART_PCM_PASS. This diagnostic compares measured seek outputs only: it explicitly does not claim tail lexical equivalence, full recognition quality, or desktop fallback/prompt/word handling. Verified host measurements are separate; exact x86 emulator inference and PSS from this overlay remain pending.
