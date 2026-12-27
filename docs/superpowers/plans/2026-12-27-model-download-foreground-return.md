# Warm download-tracker return: implementation plan and result

Isolated public QA only; no artifacts, paid runners, Android settings/permission changes, production model downloads, or merge.

- [x] Reproduce warm return on unchanged production through the actual Pipeline control, Home and launcher: both an active selection and completed rows, including a conflicting newer local destination.
- [x] Exercise expiry during positive Stop with a completed sibling, and an earlier real HTTP 404 followed by a healthy sibling. The earlier failure must not disappear.
- [x] Try observation-only readmission of the original set; check source and the real positive Compose button across the retirement/pre-resume boundary. Reject that design when it loses the queued Stop.
- [x] Keep one parked logical coordinator in `StudioJobs.kt`, with a per-deadline wake signal, original selection/clock and preserved first error. Use the RESUMED lifecycle only to wake this observer; never start new transfers, relaunch a foreground service automatically, or bypass the original storage/repair/pin checks.
- [x] Exercise the queued-confirmation race again plus all new and inherited journeys, unmodified-catalog host tests and lint. [Proof, intermediate attempts and limits](../../qa/model-download-foreground-return.md).
