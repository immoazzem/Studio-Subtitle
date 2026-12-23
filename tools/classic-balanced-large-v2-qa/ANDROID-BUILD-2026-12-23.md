# Android ARM64 smoke cross-link evidence — 2026-12-23

Source commit b21e6d497a14da4b82ab8bafc35078f628405eb9. Before building,
the added time-reversal guard test failed (exit 12) against the previous
lexicographic-only alignment check, then passed after the fix along with
the other 11 host validation cases. Exact changed blob hashes:
android_smoke_contract.h d273a3787e7bb3a219d5ddd0a023624c8c28d1d3;
test_android_smoke_contract.cpp c856fb22d8cb3d92fac74661df9a0ec05be46df1.

- NDK r27c (27.2.12479018) package size 663987688, SHA-1
  090e8083a715fdb1a3e402d0763c388abb03fb4e verified before extraction.
- Android CMake 3.22.1/Ninja 1.10.2: package size 22308647, Google repository
  metadata SHA-1 fd0a48b4a758310df8c7aa51f59840ed48fe7ed8 verified.
- CT2 source/patched Android checkout and nested RUY, cpuinfo, spdlog pins
  verified with scripts/prepare-classic-ct2.sh.
- Configured exact existing API 28 arm64-v8a/c++_shared/Release/RUY CPU
  flags plus STUDIO_CLASSIC_LARGE_V2_QA=ON. Built opt-in
  studio_classic_large_v2_qa target, exit 0, 197/197 steps completed.
- NDK readelf confirmed ELF64 AArch64, DYN PIE, /system/bin/linker64,
  Android note API 28 NDK r27c, all LOAD segments 0x4000 alignment.
  Dependencies: liblog, libdl, libm, libc++_shared, libc.
  The bundled NDK libc++_shared.so is also AArch64 with 16 KiB LOAD alignment.
- SHA-256 unstripped executable:
  bd65ee4d5d0c50b6cd56a1a59d9fc6ee3efa9681b9c1cbf87a62f4240de4a68a
- SHA-256 stripped executable:
  700d55770a1ad3569f45ea814703ef7c62f61bc1694314b63ce9c4b310b9b8e1
- SHA-256 NDK libc++_shared.so:
  f9992c4ba6b7c5a716e3a202fceb1ce029d6a2b0605838ac6b3219f489dd7970
- QA checkpoint ZIP (not APK; only binary, NDK runtime, identity output,
  checksums and instructions, no weights/private audio):
  1164166 bytes, SHA-256 220e385be58b8a45c813ce69e364c8b3bd02721d217c86a10779f9f0649b612c.
  ZIP integrity and member checksums verified. Kept privately for later QA.

This demonstrates cross compilation and link only; Android runtime,
actual INT8 effective precision on ARM, decoding/word timing, export,
long-form/thermals and S24 Ultra are **not verified**. There is no Android
device attached. No APK, app integration, production defaults or signing
changed. Next: use the validated neutral fixture and model manifest on
an authorized ARM64 device; independently verify the effective precision
and timing before integration. No third-party lab upload without owner
approval.