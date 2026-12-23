# Balanced Android bundle contract — 2026-12-23 (isolated app-source candidate)

Base main 7c952f1f248e56ab6bff3c22918185b3ca5f7213. Source head cb9db10630027c56d28f24e93f415bb9c9046d6d. This is an independent candidate; no main change, no model downloader/UI route enabled, no APK, no inference. Existing Tiny manifest, URLs, directory, route, parser and error text retained. Shared verification preserves existing cancellation, exact file set, regular file/no symlink, size/digest checks. Balanced defines its separate pinned cache name and four fixed assets; caller never attempts Tiny as fallback.

## Evidence
- Kotlin compiler 2.0.21 (same as app plugin) on OpenJDK 21, downloaded via official Maven repository with SHA1 checks of compiler dependencies; JUnit 4.13.2 and Hamcrest 1.3 verified.
- Host test against placeholder empty Balanced manifest failed as expected at key check (exit 1). Real shared verifier and manifest compiled with actual main `Subtitle.kt`, `StudioClassicCt2.kt`, and original `StudioClassicCt2Test.kt`.
- Standalone test exit 0: model manifests have distinct weight/config and cache paths; exact four pinned assets; rejects missing, extra, short, same-size-corrupted bundles; cancellation propagated; fixture positive passes. Actual previously downloaded 3 pinned Large-v2 sidecars verified using Kotlin shared verifier; absence of weight rejected (for both models) and same-size config tamper rejected. No actual model weight verification in this pass.
- Existing Tiny JUnit test class 3/3, including cue parser malformed/invalid data guards and cancellation.
- Kotlin Balanced manifest compared against independently pinned host QA Python manifest: 4/4 sizes/hashes, total 3,089,578,858 bytes. Weight 3,086,912,962 bytes is still unavailable.
- Remote source compared byte-for-byte to tested source; repeated host test and Tiny JUnit passed. Full Gradle app/native build and Android runtime were not run, no production routing claim.

## Host reproduction
From this directory use Kotlin 2.0.21 and JUnit 4.13.2 with Hamcrest 1.3:
```sh
kotlinc ../../app/src/main/java/com/studiosubtitle/{Subtitle,StudioClassicCt2,StudioClassicBundleContract}.kt \
  ClassicBundleContractHostTest.kt -include-runtime -d /tmp/classic-contract.jar
java -jar /tmp/classic-contract.jar /path/to/pinned-sidecars
```
With no sidecar path the synthetic controls run only. Full model acceptance remains mandatory before native load. Next: wire explicit model selection and model-specific atomic download/cache into isolated app path, retain default Tiny route; native precision/timing bridge and actual export gates still pending.
