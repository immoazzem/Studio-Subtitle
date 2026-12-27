# Stop keeps an already-complete model sibling only after verification

**Accepted on the isolated QA branch only.** Product [`e14459911790`](https://github.com/immoazzem/Studio-Subtitle/commit/e14459911790b0efd1227e45a9f59b32b85c4c8c); tested snapshot [`1cc864750b3e`](https://github.com/immoazzem/Studio-Subtitle/commit/1cc864750b3e64a833fe2bf95e707429cfc5678b). The latter changed only instrumentation to capture both rows in the *same* DownloadManager query. No merge, release or real model download.

### What changed

In the normal Pipeline → Download selected models → Stop downloads → Discard unfinished path, Android can finish the second selected file while Studio is still observing the first. Stop previously discarded that finished candidate without a digest check. Now Stop removes unfinished selected OS transfers before hashing anything, then checks candidates already marked successful against their exact row IDs, pinned length/SHA, staged inode and destination-replacement consent. A valid local file may independently win. Row removal is confirmed before reporting settlement; a definitive integrity/consent rejection is reported separately from an unconfirmed stop.

### Evidence

| Source | Result |
|---|---|
| [Unchanged-product red, run 52152908654 / job 161267766124](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52152908654/job/161267766124) at `eeded4fe8ea01f259acc2541e1f48f6baf981d2e` | All three fixtures reached a completed later 4 MiB VAD row behind incomplete speech. The good one was deleted. Bad bytes and a conflicting local destination produced no explanation. The older app did **not** overwrite the conflicting local file. |
| [Initial candidate, run 52153662836 / job 161270205117](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52153662836/job/161270205117) at `e14459911790b0efd1227e45a9f59b32b85c4c8c` | Host/lint and 7/8 Android cases passed. Positive fixture failed **before Stop** at a separate one-off speech-byte assertion, after VAD completion. Not accepted on that run. |
| [Accepted, run 52154471039 / job 161272830957](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52154471039/job/161272830957) at `1cc864750b3e64a833fe2bf95e707429cfc5678b` | 8/8 Android API 35 x86_64, 192 MiB heap; 342 host cases, 341 passed, one existing skip, zero errors/failures. Unmodified production descriptors for host/lint. Debug app/instrumentation built with two 4 MiB loopback substitutes. |

All three new journeys captured the first speech row RUNNING with **73,728 bytes** and the second VAD row SUCCESSFUL with **4,194,304 bytes** simultaneously, before pressing Stop. Results:

- Pin-matching VAD was published and checked byte-for-byte after Stop; both selected old OS IDs and their staging/journal were gone. Explicit retry fetched only speech. The tiny server received **one VAD GET in total**, including the original download.
- Same-length wrong bytes reached real OS success but were rejected by the pin; neither model installed and the UI explained the rejection while exiting the download state.
- A pin-matching candidate could not replace a newly appeared, unreviewed local file. Its exact local bytes remained intact; the conflict was visible.
- Five additional journeys passed: Home/return with real byte movement (73,728 → 401,408), decline/confirm Stop and unrelated-row survival, previously installed first sibling and retry, fixed-path legacy-row reattachment, and earlier HTTP 404 with either stopped or successfully published sibling (the first journey covers both Home and confirmation).

### Limits

This is **not** manual byte-preserving Pause/Resume. Stop discards partial bytes; an OS row completing after its classification tick can still be discarded. No physical S24, production CDN, trained weights, server range support, process kill during this new settlement window, or power-loss test. The existing downloader still owns background transfers and the original integrity/consent publisher remains the only installation path. Independent source review accepted the specific production diff, not a new download architecture. See the [bounded manual-pause proposal and test gates](../superpowers/specs/2026-12-27-model-stop-completed-siblings-design.md).
