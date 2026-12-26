# Model repair after a failed, removed or stopped Android transfer

**QA branch:** `qa/model-repair-terminal`, based on the [cumulative Kotoba checkpoint](QA-KOTOBA-ANDROID-OFFLINE.md). This is not a release.

## What the user can do

- If a repair fails and Android or local storage has re-stamped the installed file, Studio no longer needs another Transcribe or Translate attempt just to rediscover that the file is damaged. The transfer worker inspects the retained file after cleanup and rechecks its bytes when its previous result no longer matches. The error retains the actual failure and points to the appropriate repair, download or local check.
- Opening a repair dialog records which local destination was presented. The worker checks that identity before recording consent for its contents. A file that changes while the dialog is visible is not silently substituted, even if it has the same length as the previous file. A normal first-download choice is not permission to replace a file that appears later.
- During a transfer, confirmation follows the observed **content**, not just the file's size, mode or modification time. At the destination, a separately restored, pin-valid translator wins over the download. A different bad file is kept for fresh review. A replacement is published only after the staged data verifies and the tracked destination is checked.
- Confirming Stop asks Android to remove the selected unfinished rows before doing potentially expensive local checks. It does not remove the installed filenames or enqueue another attempt. In the tested HTTP failures the first request was the only one until a new confirmation.

## Android evidence

**Final product code:** [`b9800859`](https://github.com/immoazzem/Studio-Subtitle/commit/b98008593cc8f838bef1355b4bcb213a9b45d4c7), [CI 51972340630 / job 160689867563](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51972340630/job/160689867563): **20/20 Android**.  
**Independent test-driver rerun:** [`a2e8976a`](https://github.com/immoazzem/Studio-Subtitle/commit/a2e8976a5d81bf917e4847809589fd6df342d850), [CI 51972609735 / job 160690718006](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51972609735/job/160690718006): **20/20 Android** on API 35 x86_64 (192 MiB Java heap limit). No production code differs between the two. Both runs passed **336 host tests, one skipped, zero failures/errors**, using the unchanged production catalog, plus debug lint and debug/Android-test APK assembly.

Fourteen new journeys opened the actual editor, used its repair actions, and checked real Android DownloadManager rows and a gated loopback server. Each emitted a positive execution marker. The final driver uses the ordinary Android main Looper and accessibility actions, not a Compose test frame clock.

| Scenario | Observed result |
| --- | --- |
| Speech HTTP 404, removed OS row or confirmed Stop after metadata-only expiry | Original bytes and inode remained. The repair dialog was available immediately. A confirmed retry of the 404 fetched only the damaged file and installed verified bytes. |
| Translator HTTP 404 or different, wrong-checksum response | Retained the old file and exposed the replacement dialog immediately. The explicit retry of the 404 succeeded. Each HTTP-retry case had exactly two GETs, separated by a new confirmation. |
| File changed while an OS request was active | The valid local translator kept its original replacement inode. Different damaged speech/translator files and a translator that appeared during a first download were not overwritten. |
| File changed while a visible confirmation was open | For both speech and translation, a different truncated **or** different full-length invalid file was kept. All four cases made **zero GETs**, reported the changed file and reopened a fresh review. |
| Saved project and sibling models | Checked raw Japanese, edited Japanese, prior English, original/recovery WAV and the valid detector through the repair outcomes. Five existing transfer controls covered Home/background progress, retained verified files, legacy row reattachment, unrelated transfers and a healthy sibling after 404; a sixth exercised controlled translation Pause/Resume/Stop. |

## What failed first

- [Initial test-only baseline, 51968687083](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51968687083/job/160678324088): eight of the ten new scenarios failed. **An untouched 404 did not lose the receipt on this run.** The deterministic metadata-expiry cases re-stamped the same file without changing its bytes; earlier [speech integrity QA](QA-SPEECH-MODEL-INTEGRITY.md) separately observed real DownloadProvider mode/ctime changes. An older pause-control fixture also supplied an invalid revision string; the fixture now uses a genuine fingerprint of different Japanese wording, without weakening production validation.
- [First candidate, 51969858900](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51969858900/job/160682037315): 15/16 passed. The cold control looked for its Transcribe button before it was available. [Stale-dialog baseline, 51970125877](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51970125877/job/160682882354): both newly supplied truncated files were overwritten after one GET apiece.
- [Dialog-witness candidate, 51971248133](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51971248133/job/160686439009): 17/18; the Stop journey encountered the **test frame clock** constructing a modal on a worker without a Looper. [Focused check, 51971348004](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51971348004/job/160686755106): both truncated-file cases passed. The two full-length swaps made zero requests and preserved the bytes but returned stale guidance, motivating the final worker-routing change. The final normal-clock run above has no retries or ignored Android cases.

The speech/detector pins were separate synthetic 4 MiB files, the translator was a 393,229-byte synthetic file, and the audio was digital silence. No real model weights were downloaded; no real inference, ARM64/S24 execution, multi-gigabyte performance, terminal-cleanup process death, signing compatibility, merge, release or deployment is claimed. A metadata change before initial hashing can conservatively require fresh confirmation. The final identity check and rename do not constitute a portable atomic compare-and-swap against an uncoordinated external filesystem writer.

Follow-up: [repair transfers across real Studio process death](QA-MODEL-REPAIR-PROCESS-RECOVERY.md) covers interrupted Android enqueue, cold reattachment, completed and failed rows, and independent local file replacement.
