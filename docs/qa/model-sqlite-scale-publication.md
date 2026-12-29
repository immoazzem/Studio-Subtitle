# Android SQLite scale: an exact disposable candidate, incomplete interruption gate

**Keep real model downloads on DownloadManager; do not enable manual Pause.** On an Android 15 / API 35 x86_64 emulator, the fixture streamed **33,554,469 original bytes** out of a verified SQLite generation into a new, private file. The outside controller independently compared that file byte-for-byte to its original. A subsequent repeat extraction failed a host-side length check **before** the planned kill. The job is **red**; this is not a successful process-death, model-publication or installation gate.

[Single standard public CI run 52442053961, job 162227246419](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52442053961/job/162227246419) · [tested 9a86b36f](https://github.com/immoazzem/Studio-Subtitle/commit/9a86b36f00645cc9a9b480cac5270e28c63f9372) · [test contract first f85a48e9](https://github.com/immoazzem/Studio-Subtitle/commit/f85a48e9e7313c233bfe048f222f3c43218a3264) · [previous tiny checkpoint](model-sqlite-chunk-checkpoint.md). Attempt 1, no rerun, zero uploaded artifacts. Compared with [the prior proof](https://github.com/immoazzem/Studio-Subtitle/commit/feb99e4dbb942470c8cd985e0a219de652d13de4), the tested revision adds seven QA/workflow files and changes **nothing under `app/`**. No production catalog, verifier, network route, permission or manifest changed. A temporary debug manifest allowed the emulator's fixed loopback origin for these tests only.

## What passed

- The host generated its own 32 MiB + 37 byte fixture in 64 KiB pieces. It served the first **8,388,608 bytes** of a full response and saw the client close while the rest was withheld. One explicit request with the saved strong ETag fetched **`bytes=8388608-33554468`**, a **25,165,861-byte suffix**. Android committed the prefix and suffix in separate DELETE-journal / FULL-synchronous SQLite transactions.
- On a copy of the closed DB, the outside Python reader ran `integrity_check`, checked the exact generation, source, model, stream, original prefix, row proofs and whole pin, and independently compared all **513** rows to the source. Prefix SHA-256: `1e6db8b80f4a476c50322ae441cdec5555820e110ca2417bd23d2058cf91cfa8`; full SHA-256: `7e39e7bc161be926590e8964169a5e78492e2c1f8878c20eec287cb3a1fff9ce`.
- The same Android test, when given **only** the predecessor's terminal DB verification, failed the intended assertion **“no separate candidate”**. Actual materialization checked the original DB before creating anything, then streamed proof-checked rows under the generation lease into a fixed private file opened with CREATE_NEW, forced it, and independently reopened and hashed it. The outside reader then compared **every candidate byte** against the source. It observed exactly the original two GETs through this successful extraction; materialization did not redownload either part.
- One byte below the fixture's conservative planning threshold of **155,189,248** refused before output; the exact ceiling admitted the copy with ample actual free space. This is a synthetic ceiling, not live disk exhaustion or a hard reservation.
- A separate, cold Android instrumentation invocation found the existing full-sized candidate. Another copy and release were refused. Two Android hashes bracketing the refusal matched; the blocker, private sentinel and an unrelated synthetic file placed under the model's target basename in the emulator's normal model directory stayed untouched. The test called the normal admission gate, **not** the Pipeline UI. No link or install operation was used.

## Observed resources

4,096-byte blocks; initial StatFs available **7,366,631,424 bytes**, and **7,275,720,704** just before the copy. The DB and output are different files on the same app-private volume; neither is a production model. Numbers below are **logical / allocated** bytes. Allocation is `st_blocks × 512`.

| Checkpoint | Database | Rollback journal | Private candidate |
| --- | ---: | ---: | ---: |
| Prefix transaction open | 6,733,824 / 6,717,440 | 1,024 / 8,192 | absent |
| 8 MiB prefix closed | 8,478,720 / 8,482,816 | absent | absent |
| Suffix transaction open | 32,129,024 / 32,124,928 | 17,928 / 24,576 | absent |
| Entire DB closed | 33,878,016 / 33,882,112 | absent | absent |
| Copy at 8 MiB | 33,878,016 / 33,882,112 | absent | 8,388,608 / 8,392,704 |
| Candidate closed | 33,878,016 / 33,882,112 | absent | 33,554,469 / 33,562,624 |

The closed pair occupied **67,444,736 allocated bytes**. No WAL/SHM was seen. These are samples, not maxima or worst-case provisioning; StatFs changes include other emulator activity. Source transfers/commits/reopens took **1,387 ms** (prefix) and **5,304 ms** (suffix). Candidate materialization took **2,205 ms** including preverification (**845 ms**), checked copy/force/close (**1,126 ms**) and reopened candidate hash (**231 ms**), not the subsequent host extraction.

In the materializing process (PID 3570), initial RSS was **165,978,112 bytes** and its observed lifetime VmHWM rose to **225,546,240**. The largest sampled Java heap used was **58,672,768** and sampled native heap allocated **8,624,928**. These include the process, Android runtime, SQLite/cursors and test overhead; they are not the copy's private memory requirement. The code uses bounded row/file buffers, **not** evidence of constant whole-process RAM at multi-GB sizes.

## Where the run stopped

Three Android JUnit executions passed: seed, materialize/readback, and cold refusal. One deliberately red negative-control invocation is not a pass. Full untouched app host suite: **341 passed, 1 skipped, 0 failures/errors (342 total)**; debug lint and both disposable builds succeeded.

After the cold refusal, Android still reported a **33,554,469-byte** candidate. The host rechecked the marker/sentinel and again read the exact sealed DB (closed DB SHA-256 `c4c6c260f68d23e688d03cc964f1a7a82349bb4644f794b0987fc77883eab8d6`). Its **repeated candidate extraction** then failed `local.stat().st_size == n`. The actual host count wasn't logged. Removing the ADB reverse mapping also returned status 1. Neither event identifies the cause or proves the on-device file changed. The first full outside comparison remains valid; **the repeat did not verify**. The second scenario did not start: no new seed, no kill barrier, **no SIGKILL or cold-partial outcome**. There is also no dirty-write/hot-journal kill, power-loss or S24 evidence here.

[Prepared read-only observer b6d8a7b9](https://github.com/immoazzem/Studio-Subtitle/tree/b6d8a7b9dff3be43da97a9d95d9cde05ff343cce/tools/model-readback-observer-qa) records before/after device state, remote stat and SHA, bounded binary-command result, and host length/hash without overwriting a previous capture. Eight local classifier checks passed, including refusing a short host read with the actual and expected counts. **This observer was not run on Android** and does not establish a cause or fix. Next, instrument the extraction boundary and run the interrupted-copy scenario independently so an inconclusive repeat cannot preempt it; keep both verdicts separate. Preserve the full-byte comparison and fail closed on any disagreement. Real-model capacity, owned Stop/discard, final model publication, signer compatibility and physical S24 acceptance remain open. No APK distributed, merge, release or deployment.
