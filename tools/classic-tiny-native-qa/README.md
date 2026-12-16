# Disposable native Android Tiny CPU precision probe

Smallest direct capability proof before app instrumentation: **Bionic + actual RUY + exact official Tiny**, not APK/UI/JNI instrumentation. No new menu, model, workflow or production behavior. Do not send this executable or a QA APK to the owner. Only an already authorized private disposable endpoint may execute it. A successful x86 emulator run does not prove ARM64. No launcher makes assumptions about GitHub ARM runner/KVM support.

Prepare exact CT2 4.8.3 (commit 8d91aa08225004755360daa43deb62b35b1ed65d), using production scripts/prepare-classic-ct2.sh and its pinned submodules/Android affinity compatibility patch. For x86, additionally initialize pinned cpu_features. SDK NDK r27c + CMake 3.22.1, RUY only (no MKL/DNNL/OpenBLAS), one model replica and one worker. Use production logical-Mel sources (verified Git hashes) and preloaded CC BY 4.0 Japanese FLEURS validation row 0 with existing SHA-verified Systran Tiny prefab. All five assets are SHA checked before and after transfer; no downloads or weights in Git. Examples:

```sh
bash build-android.sh x86_64 /path/to/prepared/ct2 /checkout/app/src/main/cpp/classic_ct2 /fresh/out
ANDROID_SERIAL=emulator-5554 bash run-android.sh /fresh/out/stage /private/preloaded/assets
# ARM cross-build (no runtime claim):
bash build-android.sh arm64-v8a /path/to/prepared/ct2 /checkout/app/src/main/cpp/classic_ct2 /fresh/arm
```

For each requested type, calls the real `mayiuse_int8` check before an INT8 load, then validates both requested and actual effective compute types directly on the loaded model before creating the same shared-model Whisper instance. Never accepts fallback. The caller observes numeric RSS high-water and sampled self PSS (`-1` if unavailable). Recognition checks real 31/93s logical clips and actual generation, with 2/4 fixed sequential Mel windows. This deliberately does **not** use VAD, cue seek, or project save; it proves native decode/lifetime/cancel boundaries, not canonical long-route cue output. No encoded output transcript. Cancel performs a second native session and interrupts immediately after a real kernel result, asserting the publishable holder remains empty. The runner copy is temporary; no output files are written by the executable. For actual cancel-before-commit and short SAF/19-timing regression reuse the prior private product-path job QA separately; app memory, on-device thermal and save assertions still require app instrumentation. Report ARM64 only after execution on genuine Android ARM64, not after cross-link.
