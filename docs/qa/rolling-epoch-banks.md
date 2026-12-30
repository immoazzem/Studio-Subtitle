# Bounded rolling ownership, without growing a receipt history

**Result: qualified for synthetic, cooperative private storage on Linux and Android 15. Not a production Pause/Resume feature.** One Android bank pair accepted a fresh enrollment plus **six** explicit updates. Twelve updates used the same pair on Linux. Replaying a ticket from two epochs ago failed, even when the selected bank, length and exact model bytes matched again.

- Branch: `qa/rolling-epoch-banks`. [Tested commit `84f0a9b81436203419fcc1d465035bbcb8bbb716`](https://github.com/immoazzem/Studio-Subtitle/commit/84f0a9b81436203419fcc1d465035bbcb8bbb716), tree `423f61b658093a2df2c73b7faa3a4de881f281b5`. All 16 submitted source, test, workflow and contract blobs matched the locally verified tree. Production `app/` stayed at `c67ceffde6d6ec1efd71b53e940eca825a5bc9ec`.
- Parent: [two-publication proof `9d7cf313a89b1f3bf0f8b7647b741be493db8315`](https://github.com/immoazzem/Studio-Subtitle/blob/9d7cf313a89b1f3bf0f8b7647b741be493db8315/docs/qa/private-slot-lineage-guard.md). Its original active body, terminal database, legacy input, owner, two-publication scope and installed sentinels were left in place. No fixture was adopted or migrated.
- [Single standard public Ubuntu / Android API 35 x86_64 job 162981076915, run 52664624187](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52664624187/job/162981076915), first run, all steps green, **zero uploaded artifacts**. **148/148** host/observer tests plus the separate cursor harness; **8/8** ordinary Android instrumentation invocations plus **two separately intentional process kills**. The 18 new host checks were 11 lifecycle tests, 4 independent fence/fault tests and 3 observer/parser tests. The isolated debug/test APKs built, and its DEX guard counted 14,198 definitions with no real model origin.

## What changed

The [reusable Java primitive and integration contract](../../core/rolling-ownership/README.md) live outside every shipping source set. Two permanent raw body inodes alternate under one reader/writer lease. Each body has a fixed 512-byte metadata page. An independent, immutable enrollment binds the original fixture, both banks, both pages and the permanent guard. Each new page identifies its exact current predecessor by receipt digest and physical change stamp. The sequence cannot wrap. No caller supplies a destination or cleanup path. This component has **no delete or rename operation**.

An explicit advance checks the full pinned incoming stream before touching the inactive bank, rechecks the current state, copies and verifies the new bytes, and then issues the next page. Old and new readers cannot overlap a rewrite; unresolved, unregistered or incomplete states refuse. This is more conservative than the prior one-off slot, which allowed publication while an old reader was live. Cold inspection does not repair, recycle or advance.

The old implementation was actually run against the new contract: after its two specified publications and explicit retirement, it refused the next transition with `no new rolling transition`. The new primitive is not a longer table of fixture IDs; retained names, page bounds and predecessor checks do not depend on the number of updates.

## Independent Android observations

Real Pipeline controls first paused the original loopback transfer at **8,193 durable bytes / 3 rows**. Its process was killed. Cold reopen did not resume; explicit Resume produced **24,607 bytes / 8 rows**. The terminal SQLite stayed **40,960 bytes**. The separate new bank operations were **instrumentation calls to the unwired primitive** inside the verified admission/original-job/legacy fences, not new Pipeline buttons. Every outside observation rechecked the old foundation and the two original HTTP requests; no third request occurred.

| Epoch | Selected body | Logical bytes of five enclosed files | Allocated bytes of new scope, including directory and external enrollment |
|---:|---:|---:|---:|
| 0 | 24,607 | 25,119 | 69,632 |
| 1 | 57,391 | 83,022 | 135,168 |
| 2 | 98,333 | 156,748 | 208,896 |
| 3 | 57,391 | 156,748 | 208,896 |
| 4 | 24,607 | 83,022 | 135,168 |
| 5 | 57,391 | 83,022 | 135,168 |
| 6 | 98,333 | 156,748 | 208,896 |

Pipeline process 7192 retained physical bank inodes **492697 and 492700** through all seven states; pages **492704 and 492705** and the reader guard **492706** also never changed identity. Even at epochs 1 and 3, where the full 57,391 bytes in bank 1 were identical, the epoch-1 ticket was rejected at epoch 3 with the *entire* recorded inventory unchanged. A live reader, stale predecessor and incomplete incoming source were separately refused before overwriting anything. Closing the reader did not reclaim storage. Fresh process 9895 reopened the exact epoch-6 bytes without writes.

An outside observer then caught a genuine interrupted overwrite: process **10265** had put exactly **4,096 bytes** of the new source into the beginning of inactive bank 1, retaining the older tail. Both metadata pages and active bank 0 still matched the prior observation. An outside `SIGKILL` stopped that writer. Fresh process **10712** refused the conflicting pair: **no automatic resume, repair, deletion or new publication**. The partial bank, its old page, the selected **98,333 bytes**, original SQLite, registered legacy files and both installed sentinels were all unchanged. This proves preservation/refusal, **not** recovery of the interrupted update. It was a process death, not a simulated power cut.

## Bounds, evidence and remaining blockers

- For a configured maximum body length `M`, the five enclosed files have at most `2*M + 1,024` logical bytes. The single external enrollment is at most 2,048 bytes. At this fixture's cap of 98,333, the limit across those six regular files is **199,738 logical bytes**, independent of the number of updates. The measured Android peak of **208,896 allocated bytes** additionally includes directory and filesystem allocation overhead. The **835,584** bytes already attributed to the preserved foundation/prior experiment are *additional*, not savings: at the observed rolling peak the two scopes together accounted for **1,044,480 allocated bytes**. These are selected objects, not a free-space reservation or a model-download budget.
- Linux: twelve successful explicit rollovers; a second process with a live reader blocked a writer; contending writers with one ticket produced exactly one new generation. A separate same-JVM instance could not drop the external lease. Actual process kills during partial overwrite and after successful commit, a deliberately torn 271-byte page, same-byte replacement, older page/body replay, changed original, unknown entries, invalid capacities and missing identities were checked. Two fresh read-only processes observed the fault cases without changing them. Whole-device rollback and hostile same-UID writes were not tested.
- **Next product-facing gate:** issue a bounded, durable intent for the specific inactive bank *before its first byte is changed*. After a killed write, prove the same original job and independently pinned terminal source can finish that bank **only on an explicit retry**, while the known-good selected body remains untouched. Today the deliberate hold prevents new access even to the retained active bank; there is no safe retry built here. Then qualify true consumer-descriptor lifetime, large-model verification time and storage on the actual supported filesystem.
- The release factory still returns `null` and ordinary real model downloads remain on Android DownloadManager. No existing install was inspected or updated. There is no real catalog transfer, real device capacity, signer continuity, physical S24, ARM64, new release, or deployment claim.
