# Classic Faster: separate native silence detector and default regroup QA

Status: QA-only continuation of source-time restore/force-order/silence arithmetic. No production mode selection, no final Japanese cleanup, no SRT export, no APK release or handset claim. Balanced is untouched.

## Previously verified
The exact predecessor source `7c011bb0136af237aeb72c76683a4d1b43a932b6` passed [CI 51595223142](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51595223142): Android Kotlin unit/lint and actual ARM64 official Torch JIT vs official ONNX detector 24 inputs, 4,036 source probability rows; maximum probability gap 2.02655792e-6; no mask differences at .35/.25/.1; exact silence interval arithmetic. All 128 pure source timeline references reproduced bytewise. The official detector candidate is pinned to the independently observed revision, not proof that upstream's mutable Torch Hub master is reproducibly fixed.

## Native runtime candidate
- Official MIT Silero VAD `446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4`, 2,204,103-byte opset 16 `silero_vad.onnx`, exact SHA-256 `f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31`. The bundled license text is retained in this QA folder. Graph supplied as a separately validated file, not bundled in the production APK; no unpinned network fetch/fallback.
- `StudioStableSileroOrt` uses existing Android-compatible ONNX Runtime 1.32.0 Java CPU binding; one session per scan, explicit scalar int64 SR, state [2,1,128], 64-sample context + 512-sample source window. Distinct from Faster-Whisper's h/c decoder-input detector. Exact model-byte verification before session creation, limits 120 seconds, partial end zero-padded and no exact-boundary extra sentinel; cancellation checks before each infer and after it; no silently truncated model.
- Local real x86-64 native ORT Java scan of licensed FLEURS neutral fixture: 282 posterior rows; bitwise exact to independently executed Python ONNX graph, all three masks equal. Four red-first → green focused tests for framing, bounds, cancel and corrupt model. The standard ARM64 host CI directly compares Java native ORT and exact official Torch Hub candidate JIT/ONNX over all 24 licensed/synthetic detector inputs. Android app unit/lint compiles the actual Java API, not an Android device run.

## Default regroup
Exact pinned stable-ts fork `db1358dcc5f4ef7b252a64cdfa7f885e4d60d999`; source method oracle executes selected pinned classes and actual `parse_regroup_algo("da")` / default methods. Only default algorithm `isp_cm_sp=.* /。/?/？_sg=.5_sp=,* /，++++50_sl=70_cm`. No generic custom regexp/lock/newline operations, no Japanese cleanup. This keeps default source word order and IDs, does first/last upper-median duration clamp, punctuation split (special period exclusions), gap split >0.5, comma split only if length >=50, nearest evenly spaced length splits >70 Unicode code points, final clamp.
160 deterministic oracle cases compared all seven stage lists exactly (including Unicode supplementary chars, special periods, punctuation, zero and long word durations, boundary/tie rounding). One red case demonstrated NumPy float64 rounding of max-duration arithmetic differs from CPython Float rounding (8.038 vs 8.037); correction uses `np.float64.__round__` scaling/rint arithmetic only in the corresponding clamp setters. Original text/tokens and source-boundary gates are carried through; diagnostic overhang is preserved but cannot certify output. Twelve gzip test cases (including the red rounding case) included in Android tests; CI regenerates all 160 and verifies the subset bytewise.
MIT source notices are retained beside this file; no detector model or protected media is stored in the branch.

## Real composed oracle (next gate)
The `compare_actual_stable_timeline.py` / `StableTimelineCli` tools are for a cache-only standard ARM64 replay of the earlier real CT2 aligned word verification, followed by actual separate Java ONNX silence detector versus exact pinned stable-ts JIT, Faster-Whisper timestamp map, stable-ts force order, silence suppression, and seven default regroup stages. Source flags and any omitted text must match independently. No fresh speech-model transfer; no app selection, release or completeness claim until those checks run.

## Executed evidence (2026-12-24 UTC, exact source a56953f3bf6035edc866b44ba3e040a3909951f5)

- [Android unit/lint and ARM64 native detector/regroup run 51597347602](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51597347602) both successful. ARM64 job [159477263781](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51597347602/job/159477263781) ran 6 focused JUnit tests, all 160 default regroup differential fixtures, verified 128 earlier timeline fixtures bytewise, and compared 24 input / 4,036 actual native Java ORT probability windows to independent official Python ONNX (bit exact, maximum delta 0) and Torch JIT (all .35/.25/.1 masks exact). Android Kotlin application compile, tests + lint passed; not handset inference.
- First real composition run [51597610681](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51597610681) reproduced the earlier repeated raw/DTW/Kotlin compacted-word parity then **failed the new oracle harness**, because Faster-Whisper emits no per-word token IDs in forward word dictionaries. It made no composed-stage claim.
- Corrected cache-only run [51598513862 / 159481153588](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51598513862/job/159481153588), cache branch commit `a79d77c5cf33363e6a38e4247ec91a9c03ba862c`, separately checked out exact QA source `a56953f3bf6035edc866b44ba3e040a3909951f5`. Observed the actual upstream merge_punctuations output before its per-word token metadata is discarded by add_word_timestamps. Those independently observed groups exactly matched native/Kotlin word IDs and text. No reconstructing missing output. Existing SHA-verified large-v2 cache hit; no new ASR-model download.

| Actual licensed FLEURS test | Repeated source | Four distinct utterances |
|---|---:|---:|
| Original samples | 908,000 | 688,800 |
| Exact generated IDs / DTW pairs | 214 / 2,649 | 146 / 1,537 |
| Actual Java second-detector source windows | 1,774 | 1,346 |
| Max absolute Java-vs-Torch JIT probability gap | 7.74860382e-7 | 1.04308128e-6 |
| Differing JIT mask rows at .35/.25/.1 | 0 / 0 / 0 | 0 / 0 / 0 |
| Exact original-time nonspeech intervals | 23 | 13 |
| Exact restored, force-ordered, silence-adjusted words | 178 | 120 |
| Exact stable-ts default regroup final cues | 7 | 4 |
| Exact regroup stage snapshots | 7/7 | 7/7 |
| Timeline text covered / source bounds / regroup text covered / bounds | true / **false** / true / **false** | true / true / true / true |

The repeated source matches upstream even though source-boundary validation fails: that diagnostic **must not be exported** and is not a safe subtitle result. The four independent utterances have all four gates true in this bounded test. These Linux ARM64 source tests still do not establish full transcription accuracy, general model parity, device inference or app integration.

## Remaining pinned WhisperJAV stages

WhisperJAV v1.10.4 peeled tag `18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c` invokes JapanesePostProcessor default seven-pass word-aware dialogue processing, then segment-only stable-ts SRT export and separate SRTPostProcessor CJK sanitation. These aren't included above. Preserve the unmodified raw Japanese track and characterize each later operation separately rather than calling the current diagnostic output a final preset or subtitle.
