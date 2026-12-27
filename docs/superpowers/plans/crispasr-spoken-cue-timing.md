# Ordinary Whisper subtitle timing implementation plan

**Goal:** Correct sentence text ownership and display timing for Turbo, Large and Kotoba's shared native timed-token path. The reference is WhisperJAV v1.10.4 (18d29a5), crispasr/lines.py::tokens_rule(cut_at_pauses=False), not Classic or Chronos.

1. Pin neutral input/expected cue cases to the actual upstream Python rule and UTF-8 binding adapter. Use a controlled JNI packet only for detector/recognizer output in the Android test; keep actual project entry, grouping, parser, raw/edit publication, and disk readback. Reproduce wrong display starts, ends, or sentence texts before editing product code.
2. Separate marks from spoken pieces in the shared Kotlin assembler, preserve unrecoverable segment text/first-pass data, and repair same-start pieces without dropping dialogue. Do not change models, downloads, or recipe defaults. Limit claims to the transported data.
3. Verify independent reference outputs, complete unchanged-catalog host suite, lint, and Android project run; record evidence and limits. No signing, release assembly/upload, weight downloads, or physical-device claims.
