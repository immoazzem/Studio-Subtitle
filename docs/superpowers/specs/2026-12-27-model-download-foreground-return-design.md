# Recover Studio's tracker after Android's data-sync deadline

## What the user sees
On the normal Pipeline → Download selected models path, Android DownloadManager owns the downloads. If Android ends the app's data-sync foreground service, network bytes can still arrive. The old warm app returned to an idle Pipeline and could leave completed models staged but never verified. A fresh process already re-read the durable Android-row journal; this issue is the same process returning from Home.

## Chosen approach
Keep one logical app coordinator for that original selection. A deadline interrupts only the app's observation at its existing cancellable boundaries. Once its reads have unwound, with no open model file or network writer retained, the coroutine waits on a one-shot signal. It does not poll while waiting; Android still owns the transfer. The real service must stop immediately under the [Android foreground-service timeout policy](https://developer.android.com/develop/background-work/services/fgs/timeout).

A RESUMED Activity may wake that exact observer. It continues in observe-only mode with its original models, job start, OS IDs, first failure, and persisted repair consent. It never enqueues a model or starts a service just to return to the app. A delayed notification-permission result cannot restart the retired foreground service; the separate **Track in notifications** button remains explicit. A later Home does not cancel the OS downloads.

An explicit positive Stop latches before waking the same observer, even if its UI action was queued across the handoff. The usual Stop command discards only its unfinished rows and settles previously completed candidates through their pinned, consent-checked publisher. No later foreground re-entry revives a stopped selection. If the app process dies, the existing cold-start journal behavior applies.

## Alternatives and limits
- Telling the user to tap Download again conflates permission to enqueue with observing an existing row.
- Recreating an observer on warm return can work in stable cases, but left a real queued Stop gap between retiring the old observer and admitting the new one.
- Replacing the OS downloader for manual byte-preserving Pause is separate and **not implemented**. It requires a service-owned writer with durable offset/representation identity, exact validated ranges, shared space reservation, and a one-writer/exclusion policy for old OS rows. See [the prior manual-pause design](2026-12-27-model-stop-completed-siblings-design.md). A normal Stop still discards partial files, and an Android-managed automatic HTTP retry is not a user Pause.

**Qualification:** same-process Android API 35 x86_64, two 4 MiB loopback descriptors, real OS rows and launcher/Compose controls. Only the deadline-controller event and the delayed positive button dispatch are controlled; no global Android time/permission setting is changed. No physical device, production CDN, real weights, actual six-hour timeout scheduling, full app integration, or release qualification.
