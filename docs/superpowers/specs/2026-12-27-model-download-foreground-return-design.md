# Recover the existing model download tracker after a warm foreground return

## Problem and selected boundary
Normal Pipeline downloads belong to Android DownloadManager. On API 35 a data-sync foreground-service timeout stops Studio's tracker, not the OS rows. A cold process checks the durable journal in the view-model initializer. Returning to the existing Activity/process only refreshes extracted audio: it can show an idle Pipeline even when an old row is transferring or its verified-install step is still owed.

Real manual mid-file pause is different. The [existing design](2026-12-27-model-stop-completed-siblings-design.md) requires a service-owned writer, durable byte checkpoint/strong validator, shared storage reservation, range validation and old/new backend exclusion. Switching the translator or another production pin without those gates would risk duplicate traffic or background loss. No new transport, HTTP probe, Pause button, manifest permission, catalog pin, repair policy, pipeline filter, or service-restart behavior here.

## Approach
- Waiting for another Download tap can mix recovery with permission to enqueue. Replacing the transfer owner is unnecessary. Recover only the timed-out observer on real foreground return, in observe-only mode.
- The tracker must yield when its budget ends; the service still stops immediately. On return, wait for the retired writer to finish, avoid reviving a user-stopped/superseded attempt, and avoid racing a separately admitted job. Do not start any service or any new HTTP request on return.
- Keep the existing OS row IDs and staged files, binder ownership, storage/admission and one-writer rules, pin/identity checks, repair receipt, and explicit Stop cleanup. An ordinary Home/return without a timeout doesn't need a second observer.
- [Android 15 service limits](https://developer.android.com/develop/background-work/services/fgs/timeout) are a framework policy; a system wait is not a user Pause. Recovery should report the live OS state or actual verification failure, never infer that a file is ready from the byte count.

## Acceptance
Use real launcher -> Pipeline -> Download selected models -> Home -> launcher return in the same process; only inject the **view-model timeout handler** that the service calls, not a device-wide timeout setting or a fake transfer. Use real DownloadManager, two pinned 4 MiB localhost files, no network beyond loopback for model bytes, host/lint on unchanged catalog. Prove original-row progress and Stop after return, byte-identical verified installation when the rows finished behind Home, explicit refusal to overwrite a conflicting local file, exactly one GET per file and no FGS relaunch. All earlier eight control/Stop journeys remain gates. No physical device, full weights, production server or actual six-hour timeout scheduling claim.
