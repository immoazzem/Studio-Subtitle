# Within-cue repetition on ordinary Whisper display tracks

**Goal:** Match WhisperJAV v1.10.4’s repetition stage after cross-group duplicate handling on Turbo, Large and Kotoba, without Classic's 200-character truncation.

**Architecture:** The normal worker keeps its original segment and live-preview publication, then reuses the existing native repetition rules for display only. The unchanged timed-line parser consumes segment/token packets. Native recognition, translation, source files, account settings and release packaging are not part of this change.

- [ ] Reproduce from Home → Transcribe saved audio using six valid transport packets. Preserve all six raw records; keep a genuine apology and surname; prove cleaning after, not before, duplicate merging.
- [ ] Compare pinned native result getters + derived word records → actual Python binding → WhisperJAV timed lines and pinned duplicate/repetition stages for that input. Test the C ABI's missing-time rule separately; do not infer decoder behavior from unsupported packets.
- [ ] Reuse the curated and generic repetition layers without the Classic-only length cut, timing, speed, or interjection filters. Check long unique text, unchanged cues and cancellation.
- [ ] Verify the complete host suite/lint and the ordinary project journey on an isolated, free public CI run. No models, release artifacts, or physical-device claims.
