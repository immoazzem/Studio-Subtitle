# Balanced DTW QA: complete row coverage and word groups — 2026-12-23

Scope: isolated QA branch only, not Android application integration. The previous linked ARM64 binary and Mel fixture remain unchanged. No app APK, runtime, release or signer verification.

## Source contract
Pinned CTranslate2 8d91aa08225004755360daa43deb62b35b1ed65d `src/models/whisper.cc` computes an alignment matrix with one additional EOT row and probabilities for text tokens only. Faster-Whisper pinned commit ed9a06cd (see existing QA preparation) uses the first time per new token row and cumulative tokenizer word group sizes to form starts/ends and average probabilities. The final EOT row contributes the end boundary, not a word or confidence.

Existing validator accepted missing internal, initial or final token rows; a downstream mapping could index absent boundaries. Red against exact prior QA source: exit 13 on missing internal row. New validation requires row 0, every text row and EOT. After fix: all 15 numbered checks passed. Mapper stub returned no groups, expected red exit 16. Replaced with a pure C++ mapper consuming exact external tokenizer group lengths; validates complete token coverage, nonzero lengths and overflow-safe range. First row frame × 20 ms, mean text probabilities, zero-duration groups retained as upstream intermediate data. No Japanese tokenizer grouping, punctuation merge, cue construction, or production duration handling claimed. This QA guard retains the earlier 9-second fixture bound (450 inclusive), not a general production DTW frame limit.

## Verified
- Exact header + test blobs from QA head 848729a0999568315f6ee0384f1c3977c2bba1c8 matched tested local contents.
- `g++ -std=c++17 -Wall -Wextra -Werror -O2 test_android_smoke_contract.cpp -o check && ./check`: exit 0, 19 numbered checks, including complete, incomplete and malformed token rows/groups, EOT, two-token mean, first-frame selection and zero-duration intermediate groups.
- ASan/UBSan: exit 0 with `ASAN_OPTIONS=detect_leaks=0`; LeakSanitizer alone was unavailable because sandbox runs under ptrace, so no leak-check claim.
- No Gradle/full Android suite or new ARM64 binary run for these changes; no actual CTranslate2 DTW output consumed by new mapper. Next: use actual Japanese tokenizer split-to-word group boundaries with real CT2 alignment path and compare independently against upstream output before JNI integration, then dynamic duration limits and actual Android end-to-end export.
