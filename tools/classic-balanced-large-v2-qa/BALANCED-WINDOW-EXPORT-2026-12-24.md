# Balanced guarded one-window SRT export — Dec 24, host QA

Source/test checkpoint 32fa3a9b6618ea0c0a6cf7afc8ff169739d01050; all four files fetched back and matched tested bytes. Main unchanged.

App-package QA-only StudioClassicBalancedExport.decodeVerified now invokes existing verified native decodeWordsVerified, then timestamp seek, measured word allocation, smoothing and actual Subtitle.srt(preserveRecognizerSpacing=true). Strict one full 10ms-aligned normalized 16kHz PCM window 320..480000 samples (20ms..30s); no VAD or multi-window policy. Rejects capped/noSpeech/invalid special tokens, missing IDs/words/DTW, timestamp-only, unmeasured fallback, partial retry tail, cross-segment word groups, invalid/overlapping word or cue bounds, blank/control/CR text that serializer could discard, and any text/token loss. Retains raw immutable word evidence plus smoothing and cues. EMPTY_DECODE only genuine zero generated IDs, not a claim of silence. This conservative gate can reject desktop-valid timing; it is not a production fallback.

## Verification
- Actual Kotlin 2.0.21 red identity shim: all 5 new JUnit failures; green all 35 tests (5 new incl supplemental overlap and absent model checks, 30 prior).
- Synthetic CTA1 fixture through actual parser and real pinned large-v2 vocabulary (size/SHA), actual token grouping/seek/allocation/smoothing and actual SRT serializer. Independent expected output executes pinned Faster-Whisper find_alignment plus duration, punctuation and full subsegment loop using actual tokenizer.json, tokenizers 0.21.4/NumPy 2.5.5; pinned Git blob and asset hashes checked.
- Byte-exact two-cue SRT, including timing and Japanese text: 00:00:00,000–00:00:00,400 こんにちは。; 00:00:00,980–00:00:01,800 おはよう。. Six real vocabulary text IDs, legal synthetic DTW path, 2-second window. Reproduce via WindowExportFixtureCli.kt and verify_window_export_fixture.py.
- Real positive native inference is NOT run on this entry; absent bundle and invalid PCM tested, not runtime success. Prior actual 9-second host INT8 decode predates this route. No Android build, ARM64 device, job/UI or signing/release evidence.

## Next
Use a real neutral clip with verified actual large-v2 runtime (prefer retained assets; do not blindly redownload 3.09GB). Capture actual CTL1/CTA1 output, run this guarded export and characterize any conservative rejection with exact reason. Multi-window/VAD original-timeline mapping, independent acoustic anchors, actual Android execution and signing remain required.