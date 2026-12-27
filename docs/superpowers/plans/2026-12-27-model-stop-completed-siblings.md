# Keep completed model siblings on Stop: implementation plan

> **For agentic workers:** Use superpowers:executing-plans for test-first execution of this bounded slice.

**Goal:** Avoid redownloading a fully received, valid later model when stopping a still-running earlier transfer.
**Architecture:** Keep Android DownloadManager and serialized publication. Classify selected rows on the single existing worker at confirmed Stop, cancel active transfers before any hashing, then settle previously completed candidates through the original integrity/consent path.
**Tech stack:** Kotlin, Android SDK 28+ (target 35), stat/size/SHA model verification, Android DownloadManager; no added permissions, libraries or model weights.
**Spec:** [Design and future manual-pause gates](../specs/2026-12-27-model-stop-completed-siblings-design.md).

## Global constraints
QA branch only, public standard runner, synthetic loopback payloads, no uploads or signing. Do not treat a byte count or a stop/retry cycle as a resumable download. Do not overwrite an unreviewed or changed installed file. Do not run the independent strict-dialogue policy experiment here.

## Tasks
- [x] `ModelDownloadControlJourneyTest.kt`: hold the earlier Android speech row incomplete; release VAD until its actual OS status is SUCCESSFUL and the full 4,194,304 bytes are present, but not yet installed. Reproduce through ordinary Pipeline controls.
- [x] Run unchanged product. Expect the verified candidate to be deleted, bad-completion rejection to be unexplained, and a destination conflict to be unexplained; require the correct red before product edits.
- [x] `StudioModelTransfer.kt`: capture successful (model, row ID) candidates and immediately remove all other selected rows before any potentially long reads. Settle candidates via existing observer in a one-terminal-row-only mode; a stale/missing/non-successful ID must never wait/resume, and no file can bypass the usual preinstall and replacement checks. Propagate cancellation; retain unresolved journal entries for cold recovery.
- [x] `StudioJobs.kt`: distinguish active rows removed, successfully settled models, and rejected completed candidates. A parsed verification/consent rejection with confirmed cleanup is a completed Stop plus an actionable issue, not a stuck job; ambiguous cleanup remains unconfirmed. Keep Stop admission closed throughout.
- [x] Check valid VAD bytes survive and retry issues no second VAD GET, same-size corrupt data is rejected, and new local destination bytes remain unchanged. Maintain background, old journal, error-sibling and already-installed-first behavior. Run host tests and lint against the unaltered production descriptors and record actual red/green job IDs and counts.
- [x] Review scope against the design; publish only source/proof on the isolated branch. Physical S24, real weights and manual mid-stream pause are **not** verified by this fixture.

**Outcome:** [Verified red/green evidence, first-candidate test issue, and limits](../../qa/model-download-completed-sibling.md).
