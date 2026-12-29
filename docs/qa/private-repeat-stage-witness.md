# Repeat fixture: Android quota refused after staging, before the pointer switch

**Decision: keep repeat downloads in QA.** One explicit **Publish fixture 2** click on the API 35 x86_64 emulator reached the verified staged state, then failed the software quota check before switching the active pointer. The device was not low on actual free space. This establishes the cause of **this** run; the [previous timeout](https://github.com/immoazzem/Studio-Subtitle/blob/1b7fd7be24bbc0a8fae7b6107b00f0e545d4be83/docs/qa/private-repeat-admission.md) did not preserve enough evidence to assign it a cause.

- Branch `qa/private-repeat-stage-witness`; [tested commit `d60718a5db37e62afffa0752ae040de1cde9998a`](https://github.com/immoazzem/Studio-Subtitle/commit/d60718a5db37e62afffa0752ae040de1cde9998a), tree `830aceeb38e1f32df0ef337f1c4e42bc7a424c79`. All 17 changed blobs independently matched the tested worktree. Production `app/` remains `c67ceffde6d6ec1efd71b53e940eca825a5bc9ec`. No capacity parameter, real model, installed user data, shipping route or release changed.
- [Run 52619371479, job 162829647028](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52619371479/job/162829647028), attempt 1, standard public Ubuntu 24.04. **112/112 host and observer tests passed** locally and in CI, plus the separate read-cursor harness. Both disposable debug APKs compiled; the DEX guard inspected 14,148 definitions, including the test-only witness, and the read-only x86_64 identity helper was 10,032 bytes.
- **Android: three ordinary instrumentation cases passed, one failed, plus one separately intentional process kill.** The original failing settlement assertion remained red. The owned emulator was cleaned up, there were zero uploaded artifacts, and no runtime retry was made.

## The two different capacity checks

The actual disposable Pipeline paused at **8,193 bytes / 3 SQLite rows** before PID 2156 was killed. A fresh process stayed paused; explicit Resume completed the **24,607-byte** synthetic payload in **8 rows**. The foundation Publish, Settle and explicit retirement were verified anew in PID 3880. In PID 4474 the low-budget control again refused **33,931,263 bytes**, one below the quoted minimum, without creating a follow-on namespace or changing the original allocation.

The positive button dispatched exactly one accessibility click in PID 4474 with the unchanged allowance, **33,931,264 bytes**. The bounded publisher journal lives outside the measured directories. Its accepted quote and its tail-gate totals were checked against a separate ordinary-UID file inventory:

| Measured point | Selected paths | Attributed allocation | Actual usable space sampled by app |
|---|---:|---:|---:|
| At admission | 19 original entries | 221,184 B | 7,160,057,856 B |
| After staging, before pointer replacement | 31 entries including the 12 new ones | 393,216 B | 7,159,615,488 B |

The software quote allowed **155,648 B** of growth above the existing entries and the **33,554,432 B** safety floor (64 KiB metadata allowance + 28,672 B rounded predecessor + 61,440 B rounded candidate). The actual staged increment was **172,032 B**. At the second check, selected allocation plus the floor required **33,947,648 B**, **16,384 B more** than the quote. The journal recorded `PUB_STAGE_VERIFIED → PUB_WAIT_BEGIN → TAIL_GATE_BEGIN → PUB_FAILED` and `IOException: capacity changed` from `RepeatFixture.tailBudget`. There was no successful switch or settlement phase.

The outside reader matched all **19** pre-action and **31** post-action per-path device/inode, logical-size and allocation records. On this filesystem, *each* of the 31 observed entries had 4,096 B more attributed allocation than its logical size rounded to 4 KiB, including the empty mutex files. This is measured inode accounting, **not** proof of a particular xattr, unique physical disk consumption, a hard reservation, or a universal Android surcharge.

## What the live outside reader found

The test held PID 4474 at a failure barrier before releasing its original timeout assertion. The accessibility click had been accepted; no settlement receipt appeared. The last successful action receipt was still step 0 `LOW`. There were 11 named children in the staged follow-on directory, all known, with the operation, single-link issuance/ready records, candidate and pending pointer present. Its active pointer still named the registered copy of the predecessor. Candidate contents and issuance were checked against the original parent context, not just a matching filename.

| Fixture body (device 65070) | Inode | Logical | Allocated |
|---|---:|---:|---:|
| Original namespace's still-active source | 492777 | 24,607 B | 32,768 B |
| Follow-on's separate, still-active predecessor copy | 500470 | 24,607 B | 32,768 B |
| Exact candidate named by the pending pointer, **not active** | 500474 | 57,391 B | 65,536 B |

Original retired namespace bytes/identities, the three distinct legacy entries, and the original 216-byte archived owner (inode 492461, no live owner) matched. The terminal SQLite remained byte-for-byte unchanged at **40,960 B** with all 8 rows and 24,607 payload bytes; both installed sentinels matched. The fixture served exactly the two expected GETs (original and explicit resume). No third namespace existed. The observer did not adopt, clean up, repair, retry or finish the stalled registration.

The independent reader verified file identity and content; native birth time/generation came from the qualified receipts, not from a second ioctl by the observer.

Five new host/observer controls distinguish the measured calibrated shortfall from a real pre-existing-namespace refusal, reject malformed or incomplete evidence, and check that the host releases the failure barrier only after observing the matching live PID. None substitutes for the Android readback.

**Next gate, not implemented:** make the *pre-registration* quote account for the full staged inventory on a demonstrably supported filesystem (or refuse before creating it if that bound cannot be established). Test the declared threshold and one-byte-short boundary independently before another Android acceptance attempt. Do not substitute a blanket quota increase or lower the safety floor. Follow-on settlement, retirement/contention, repeated cold reopen, physical S24 behavior and production downloads remain unqualified.
