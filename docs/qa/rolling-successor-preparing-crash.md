# Cold Pipeline after Android accepted enqueue but before Studio stored its ID

**Pass in the disposable Android 15 emulator.** Android DownloadManager returned row **11**. The host killed the default process while the real enqueue caller was still blocked immediately before its positive-ID commit. On a fresh ordinary MainActivity → Pipeline launch, the original watcher recovered that same row, verified the same staged file and finished it. It did not start another download.

[Standard public run 52863002410 / job 163649009586](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52863002410/job/163649009586) tested [db052ee48421b6d6d010d721b9058951ce9e5a7f](https://github.com/immoazzem/Studio-Subtitle/commit/db052ee48421b6d6d010d721b9058951ce9e5a7f) on `qa/rolling-successor-preparing-crash`. QA tree `d0f490f658e03509e411c308ead89a00ef6c763b`; tracked app tree `c67ceffde6d6ec1efd71b53e940eca825a5bc9ec` unchanged. This builds on the [positive-ID watcher control](https://github.com/immoazzem/Studio-Subtitle/blob/261846f0f3b0af0e80f0178e1e101fa855061820/docs/qa/rolling-successor-auto-watcher.md).

## What survived the crash

The real transfer committed its normal three-key PREPARING journal, then invoked the real `DownloadManager.enqueue`. Only the disposable fixed neutral model had a nonreturning test barrier following that call. Its latch captured the returned ID and token **in process memory only**. Instrumentation published test evidence, not recovery authority. The ordinary cold code cannot consult the latch or instrumentation markers.

The independent observer queried the sole real provider row, verified its exact source, local stage URI and token-bearing description, then read the stage through EOF. Each held read saw a **4,194,304-byte** preallocation with exactly **589,824** leading R bytes and a zero tail; SHA-256 `31cc230dba7c1f369e194ce6e2ed641c7aefffbebc68bc856619fc5599e0d96d`. Android reported only **73,728** bytes at those same boundaries. Neither preallocated length nor the progress counter measured the downloaded prefix.

| Boundary | Default process | Independent native reader | Persisted ID | Real row | Stage / final dev:ino |
|---|---:|---:|---:|---:|---|
| Real binder return, before positive-ID commit | 8242 | 8538 | -2 | 11 | 43:49649 |
| After literal SIGKILL, no default process | none | 9031 | -2 | 11 | 43:49649 |
| Cold refusal controls, still before Activity | 9089 | 9338 | -2 | 11 | 43:49649 |
| Ordinary Activity watcher, competing observer refused | 9089 | 9666 | 11 | 11 | 43:49649 |
| After verified publication | none | 9979 | cleared | absent | 43:49649 |

The PREPARING XML remained on `65070:500609`, raw SHA-256 `0c3252ff796d12652f700df1e3557d61a344469334a0767d193a530b151e93d3`, including across process death and the pre-Activity controls. The watcher changed only the ID to 11. The resulting XML was independently read at `65070:500029`, SHA-256 `d31950c94f8862db2d139e856ae68e2a8cc3ad653bb5bada26c46ed84009d1fa`; stage token `a5770f0d-cfc7-4a76-aeec-7ce7b7d367e7` and loopback request source stayed identical.

## Why the cold recovery qualified

The automatic candidate requires the exact single model pin and a continue-only request. Inside the original verified retirement handoff it compares a bounded raw on-disk journal against the in-memory preferences, checks the sole complete binder identity, validates the canonical volume and staged descriptor/path inode, and repeats the snapshot before the one permitted -2 → positive-ID commit. It re-reads the resulting journal, checks that every other field and physical transfer/retirement identity is unchanged, then binds the exclusive watcher grant. The grant is revalidated at each observation and immediately before publication. Mismatches do not route to ordinary failed-transfer cleanup.

Negative instrumentation projected absence, duplicate and unrelated rows, nonpositive ID, wrong source, wrong description/token, wrong or empty destination, wrong size and failed status through the actual read-only qualifier, starting from the real live row. These are **projected negative inventories**, not additional real provider rows: the experiment never enqueued decoys. The cold raw PREPARING XML stayed byte-for-byte unchanged. Old continue-only, wrong model pin/flag, duplicate transfer, stale lease/grant, competing exact observer, and original writer/owner claim controls also refused.

The initial crash was still **inside** the original retirement callback. Two independent kernel probes of each fence reported WRITE held by the enqueue process (8242), then FREE for both immediately after its death. This was the short handoff qualification, not a reopened old transfer. Original generation `2976ab20-4d35-407f-a5f4-3f1e096a8b26`, SQLite `65070:499961`, owner `65070:500047`, bank body inode 500369, permit `65070:500318`, decision `65070:500317`, job fence `65070:500049` and bank fence `65070:500372` retained their expected identities. Original HTTP traffic stayed at the seed GET plus its original explicit range resume.

## Outcome and limits

The live Pipeline showed **Downloading qa-retirement-provider**, **Stop downloads** and progress **0.017578125**. Only after independent qualification did the peer release the remaining **3,604,480 bytes**. The successor used **one TCP connection, one GET and no Range request**. Final independent read: exactly **4,194,304 bytes**, same inode, SHA-256 `342928e7f6607489ad263aa27da11204fabc837f9a545cdf2cf7c3679ae900ef`. Row, staging name and journal cleared; the ordinary watcher ended without an error after Downloading → Verifying → ready.

**Accounting:** 145/145 focused host checks both locally and in CI; unchanged app host suite 341 passed, one skipped; two ordinary instrumentation passes plus five deliberate literal app-process deaths; 18 quiet inventories (five with no default PID). One standard public run, no rerun, zero artifacts, successful emulator cleanup.

**Next bounded check:** kill the real caller on the other side of the binder boundary, after durable PREPARING but before enqueue. Prove the cold ordinary Pipeline sees no real row and neither promotes, removes, nor automatically reissues anything. This pass is not evidence of arbitrary same-path replacement while the app is dead, a genuine multi-row conflict, network disconnect/Range recovery, provider process death, ARM64/S24 behavior, trained model operation, signing or safe install-over. Shipping manual Pause and mixed routing remain off. No merge, release or deployment.
