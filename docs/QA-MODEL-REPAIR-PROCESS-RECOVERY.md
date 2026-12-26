# Repair downloads after genuine Studio process death

This isolated QA branch follows [terminal repair QA](QA-TERMINAL-MODEL-REPAIR.md). It is not a release.

## Verified result

**Product:** [d305740e](https://github.com/immoazzem/Studio-Subtitle/commit/d305740ec6aa65a6de2fdd396ba400344532bb07). **Tested revision:** [22994588](https://github.com/immoazzem/Studio-Subtitle/commit/229945889adefb06c0144dd0880e73a7eb7d678a). Only test-driver files differ. [Full CI 51980243684 / job 160714798106](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51980243684/job/160714798106) passed **11/11 real force-stop journeys and 3/3 regression controls** on Android API 35 x86_64, 192 MiB Java heap. The unchanged production-catalog host suite was **336 passed, one skipped, zero failures/errors**; debug lint and assembly of debug/app-test APKs passed.

| User-visible outcome | What the final Android run witnessed |
| --- | --- |
| Already-accepted repair survives even before Studio saves Android's ID | System row 1 completed while the app had no PID. New PID 3366 found it, installed the verified model and retired the row with one GET, not a second transfer. An ordinary recorded speech transfer completed the same way. |
| Still-active translator repair reappears in Pipeline | A new process read the original running row 13, showed its live stage in the normal Pipeline, then finished and retired that same row with one GET. |
| Local replacement wins | In two speech cases a distinct wrong file inserted independently was kept, down to its inode, and a fresh replacement prompt was immediately available. A pin-valid independently restored translator also kept its own inode; the redundant staged file did not overwrite it. |
| HTTP failure, invalid staging and removal | Both speech 404s, including interrupted registration with a failed row whose local URI was empty, retained the old model and identified HTTP 404. Wrong-checksum translator staging was rejected. After a completed-but-removed row, the message said Android did not list it. Dismissing each new review made no request. |
| Death before Android enqueue | Zero repair GETs. An independently submitted DownloadManager row used the **same URL** but had a different reference and destination. Its ID and exact file survived. |
| Old flows | An explicit fresh speech retry after 404 made its second GET only after confirmation; a dialog-time same-length translator change made zero GETs; an older fixed-path download reattached and stopped. |

Across the 11 new journeys there were **10 Studio repair GETs** total, one for each confirmed request that actually reached Android. The separate same-URL control made one additional tagged GET. Nine responses finished at the host with no Studio PID before cold inspection; the live translator was deliberately released after reattachment and the unstarted case had no repair response. All journeys checked saved project data. The three independent filesystem-writer setup invocations are not additional counted feature journeys.

## The defect

Studio used to ask Android DownloadManager to start a download and only then save its returned ID with the user's repair choice. A force-stop between those two operations lost the only association: Android could finish transferring a model while Studio was stopped, but opening Studio again did not verify or install it.

[Unmodified product baseline, CI 51977953133 / job 160707563281](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51977953133/job/160707563281), revision [ee6db9e8](https://github.com/immoazzem/Studio-Subtitle/commit/ee6db9e8ea2c4b78f09d1ff01394d8a59c9f4621):
- Android row **11** was live with no Studio record. After `am force-stop`, the loopback server completed the body with no Studio PID. A different process found the same row successful, with one model GET. Opening the actual app left that row orphaned and watching no downloads.
- Killing Studio just **before** Android enqueue produced no model request and no actionable result on reopen. The test's independent same-URL download was not an approved substitute.
- Positive control: already-recorded row **13** reached the same successful Android status while Studio was stopped; a fresh Studio process installed the verified bytes, kept project data and retired the row. One model GET.

Two earlier driver runs are not evidence that force-stop cancels Android's downloads. [51976064754](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51976064754) stopped at a missing server-completion marker. [51977052426](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51977052426) exposed an idle test connection and old DownloadProvider records which survived clearing app data. The corrected fixture streams small chunks while gated, isolates prior synthetic rows, and distinguishes the sending process, the actual Android row and Studio's decision.

## Change

Studio durably records the chosen destination's content grant, a unique staging filename/reference and the requested source **before** asking Android to start the transfer. The normal case stores the positive Android ID as before. Only an interrupted registration scans this app's DownloadManager rows, on the worker thread. Recovery matches the unique request reference and original source, and checks the destination URI when Android supplies one; an Android failure can leave the URI empty. A duplicate/mismatched identity is not adopted.

A cold observer never submits another transfer. If no matching Android row remains, Studio checks the retained local file and offers the appropriate new decision. An empty result cannot distinguish a request that never started from one Android accepted and later removed. A resumed, successful transfer still has to pass the pinned content check and the destination-consent check before publishing. Existing positive-ID and older fixed-staging records remain separate.

The first candidate's status wording was separately tested in [CI 51979147914 / job 160711372176](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51979147914/job/160711372176). Android completed row **13**; the cold test independently removed it before opening the Activity. Studio correctly kept the damaged file, but wrongly said Android had never started the download. The final wording describes the observable fact instead: Android does not list that transfer.

[Candidate CI 51978831642 / job 160710356743](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51978831642/job/160710356743) passed the previously orphaned transfer, normal cold completion, and visible live translator reattachment. It stopped when Android denied a shell `run-as` write to the scoped external model directory. [CI 51980065556 / job 160714233422](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51980065556/job/160714233422) independently repeated those three successful controls and the same shell limitation at the final product revision. The final writer does not grant permissions or use root to edit model files. A distinct, short-lived instrumentation process with normal app storage access restores the donor by rename, without opening the Activity or creating Studio's controller. The host stops that writer before finishing the network response; the ordinary cold Studio process has a third PID. This is an independent scoped-file replacement, not a claim that arbitrary Android apps can write Studio's files.

## Scope

The app UI starts the repair through the real editor and confirmation dialog. A host-owned loopback server keeps serving without the app. The test validates the actual old PID, runs `am force-stop`, verifies that PID is absent, starts a new process, observes DownloadManager directly before constructing the app controller, and cold-opens the normal Activity. The separate consent/ID timing witness exists only in the disposable CI debug build. No Compose test frame clock or real model weights are involved.

The QA speech/detector pins are separate 4 MiB files; the translator is a 393,229-byte fixture. Raw Japanese, edited Japanese, existing English, project metadata, source/recovery WAV and healthy sibling files are checked against their pre-repair bytes. These checks are not inference, S24/ARM64, multi-gigabyte performance, a power-loss test, a claim about all manufacturer force-stop policies, a recovery mechanism for old unjournaled orphans, or an installer/release. A racing external writer between the last target check and rename is not a filesystem compare-and-swap.
