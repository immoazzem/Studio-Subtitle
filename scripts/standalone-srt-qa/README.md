# Standalone SRT DocumentsUI QA (Android 15)

Use a disposable checkout based on `32959f5ad13ecd6bb19f173b30489da92acc8b0b` plus the
production SRT import patch. Copy this script and both SRT files into
`scripts/standalone-srt-qa/`, and YAML into `.github/workflows/` on a disposable authorized
branch. Workflow dispatch only. Never merge this fixture.

No debug hooks: the workflow launches the regular app and uses Android's actual system document
picker and create-document picker. It uses synthetic Japanese subtitle text, no media or speech
processing. The script drives visible controls via accessibility XML, checks clips' exact time
labels, validates no project from reversed timing, adds an ASCII edit while preserving both
Japanese lines, force-stops/reopens, exports via SAF, and verifies both cue boundaries and
original input bytes. App-private project metadata is read only in the disposable, debug app
to verify no media URI, audio, or raw ASR results. It checks the English translation action is
present; it never requests or fakes translation.

This script assumes a fresh English Android 15 stock AOSP/Google APIs DocumentsUI picker with
Downloads root and no filename collisions; default emulator layout is 900×1950. No app source
modification other than the preexisting production feature and ephemeral x86_64 ABI override.
Run captures PNG/XML plus both exported and source SRT files. No release/device validation.
