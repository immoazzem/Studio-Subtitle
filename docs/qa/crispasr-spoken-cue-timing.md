# Ordinary Whisper Japanese subtitles: sentence ownership and spoken timing

On isolated branch `qa/crispasr-spoken-cue-timing`, the default Turbo, Whisper Large and Kotoba-CrispASR rows now share a corrected **display-cue** rule. Previously, a late closing mark could keep a finished sentence onscreen, the opening quote of the next sentence could land on the preceding line, and two sentences with one onset could appear in reverse reading order. The recognizer’s raw Japanese segment track is not retimed or rewritten by this change.

The reference is [WhisperJAV v1.10.4 `crispasr/lines.py`](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/crispasr/lines.py), specifically `tokens_rule(cut_at_pauses=False)`, and the pinned [UTF-8 binding adapter](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/crispasr/engine.py). The three upstream row definitions all select this rule. It is **not** the pause-splitting Parakeet rule or a Classic/Chronos timing method. Standalone ASCII/full-width decimal points and time gaps do not trigger new sentences. Only leading and trailing marks are separated from a token; the algorithm does not invent an internal timestamp for a token that has punctuation inside.

## Reproduction and correction

The starting point was the cumulative [7b9bdfe8 checkpoint](https://github.com/immoazzem/Studio-Subtitle/commit/7b9bdfe83fc3790d4cef4ee8397db1b08b6ac965). The affected parser was also identical on main `7c952f1f`. Only two production files changed: the shared [JNI result parser](../../app/src/main/java/com/studiosubtitle/NativeAsr.kt) and the [marks/spoken-unit assembler](../../app/src/main/java/com/studiosubtitle/StudioCrispSpokenLines.kt).

1. First [red host job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52116381491/job/161150837595) at `819497dc` reproduced the quote/timing defect. Its companion Android job did **not** establish a product red: an obsolete synthetic decoder rendezvous looked under the wrong directory after verified model aliases were introduced. That wait was removed **only** from the geometry fixture.
2. Corrected [Android red job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52116821483/job/161152250933) at [92feec4c](https://github.com/immoazzem/Studio-Subtitle/commit/92feec4c32ce106d02240696db48a26b1a4fa193) ran the existing product, published its three raw segment records, and failed on actual saved display cues. Its [complete host suite](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52116821483/job/161152250682) also failed on the new assertion.
3. At [5776dbae](https://github.com/immoazzem/Studio-Subtitle/commit/5776dbae234e2ea38877ce20b1709a5164c45262), both [jobs passed](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52117189499).

### Ordinary Android project

In the [API 35 x86_64 job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52117189499/job/161153429835), **1/1** instrumentation test passed in a 192 MiB Java heap. From Home it opened a saved, neutral eight-second silent WAV and tapped **Transcribe saved audio**. The debug fixture supplied three VAD regions and three little-endian, model-format segment/token packets, not expected subtitles. The normal model-file checks, media worker, native packet parser, cleanup, atomic publication and on-disk raw/edited project reads ran in the app. The Android packets and test actions were unchanged between the corrected red and green.

| Synthetic segment | Saved on old product | Expected and saved on corrected product |
| --- | --- | --- |
| `「風。」『雨？』` | `「風。」『` at 900–1260 ms; `雨？』` at 1280–1550 ms | `「風。」` at 1000–1120 ms; `『雨？』` at 1280–1420 ms |
| `朝。昼！夕` | At the shared onset: `昼！` then `朝。` | One cue at 3000–3150 ms with `朝。` on line 1, `昼！` on line 2; `夕` at 3220–3370 ms |
| `値3.5．次` | One cue | Still one cue at 4910–5570 ms, despite a long gap and two types of dot |

A new store instance read the same five edited cues and the same three original raw segment records. Their original ranges remained 900–1560, 2900–3550 and 4900–5580 ms. The default Turbo route was exercised through the Android UI; Large/Kotoba use its production assembler but were not each separately selected on-device in this run.

### Independent host differential

The [public host job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52117189499/job/161153429532) used the **unmodified production model catalog**, ran full debug unit tests and lint, and reported **338 tests: 337 passed, 1 skipped, 0 failures/errors**. The [oracle](../../tools/crisp-lines-qa/oracle.py) checks the hashes of the two original Python files, then executes upstream's byte adapter and line rule. It does not substitute a second transcription or rewrite the expected geometry in Kotlin.

The actual Kotlin JNI-packet parser matched **141 groups / 238 expected cues**: 13 fixed, inspectable groups (16 cues) plus 128 deterministic held-out groups (222 cues). Inputs covered quoted Japanese, same/reversed/overlapping timestamps, sentence marks within one token, mixed scripts, split UTF-8, decimal points, missing token times without word metadata, boundaries and group offset clamping. The job checks the count reported by the Kotlin test, not only the count generated by Python.

## Limits

This is parity for the **representable, text-accounting timed-token line stage**, not full desktop output parity. The JNI packet has segment and token data but does not transport the separate word records that the desktop can fall back to. If timed tokens cannot account for the segment text, Android preserves the whole segment rather than silently dropping its text. Malformed-byte recovery and downstream cross-group cleanup are not asserted equivalent. No changes were made to FireRed, ASR weights, Classic Faster’s upstream stable-ts blocker, or Chronos/translation controls.

No trained recognition model was downloaded or executed; this test cannot tell whether a recognizer heard the right words. No ARM64 release build, signature, upload, install-over, physical Galaxy S24 Ultra test, merge or release was performed. The green run reported no workflow artifacts.

**C ABI boundary clarification:** The 141-case comparison above built Python binding objects directly. It checked the post-binding line rule, not which timestamps an ordinary decoder can publish or how the real binding converts invalid pairs. The [within-cue checkpoint](crispasr-within-cue-repetition.md) subsequently tested the real pinned getters, word builder and Python reader on staged records and audited the normal producer's interval clamp.
