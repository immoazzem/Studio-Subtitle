# Two direct publications in one qualified synthetic slot

This is a storage and ownership experiment, not a production download feature. The previously qualified 24,607-byte original stays outside the new slot as a permanent trust anchor. Neither that body nor the legacy source is copied into a new generation or eligible for removal. A fresh, explicitly generated 57,391-byte body becomes active in the new slot. The next publication issues 98,333 bytes into the **same** slot. Only its own, independently identified 57,391-byte predecessor can subsequently be retired.

- Branch: `qa/private-slot-lineage-guard`; [tested commit `974ff02fc526c9c201d245824aab596d3d162b6b`](https://github.com/immoazzem/Studio-Subtitle/commit/974ff02fc526c9c201d245824aab596d3d162b6b), tree `50bab026d2febf6d8f36a656ef780f56a48f99a6`. All 14 QA file blobs match the locally verified tree. Production `app/` remains `c67ceffde6d6ec1efd71b53e940eca825a5bc9ec`.
- Parent: [two independent repeat histories and their calibrated quote](https://github.com/immoazzem/Studio-Subtitle/blob/00f8d9b0042c648fcd0494ae5d4f29765bea4a67/docs/qa/private-repeat-inventory-quote.md). No old history is automatically migrated, adopted, or cleaned up.
- [Single focused public CI run 52647971968, job 162925911688](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52647971968/job/162925911688).

## Actual Android result

**Accepted for two fixed synthetic publications on API 35 x86_64.** First and only standard public Ubuntu 24.04 run: all steps green, **130/130 host checks** plus the separate read-cursor harness, **5/5 ordinary Android instrumentation cases passed** plus one separately and deliberately killed pause process. Debug/test APKs were disposable; the DEX guard counted 14,180 definitions and found no real-model origin. The run uploaded **zero artifacts**.

| Outside observation | Slot entries, including outer receipts | Slot-attributed bytes |
|---|---:|---:|
| One-byte-short request | 0 | 0 |
| 57,391-byte first publication; reader opened | 8 | 114,688 |
| Issued 98,333-byte successor, before pointer replacement | 14 | 262,144 |
| Pointer settled / retirement refused / reader closed | 13 | 253,952 throughout |
| Explicit retirement; same state in fresh process | 12 | 188,416 |

In Pipeline PID 4639, each action received one positive accessibility click. The ordinary-UID outside observer saw the *same* 57,391-byte inode (device 65070, inode 500607) both before publication and when both bodies existed. Before the pointer replacement it read both exact bodies, the active old pointer, the separately issued successor pointer and their registered native creation tuples. The pending pointer's inode became the active pointer; the operation inode became the settlement receipt. The successor (device 65070, inode 500291) kept its 106,496-byte allocation through retirement.

Fixed selected inputs occupied 647,168 attributed bytes including the original 406-byte seed receipt and both previously defined synthetic calibration specimens. Required software quota was **34,463,744** = 647,168 + 262,144 + 32 MiB; **34,463,743** created no slot, while equality admitted the fixture on a device with room. Explicit retirement, only after the reader had closed, removed exactly the old body's **65,536 attributed bytes**. The reduced slot plus fixed inputs finished at **835,584 bytes**, including the calibration overhead; the former independent-history run ended at 942,080. No hard free-space reservation or real low-disk event is implied.

The original Pipeline transfer paused at 8,193 bytes / 3 rows. An outside process killed PID 2165; cold reopen did not resume. Explicit Resume completed 24,607 bytes / 8 rows. The retained original active body, terminal 40,960-byte SQLite, archived owner, all three legacy entries and both installed sentinels were verified unchanged through the new actions. Cold PID 6713 reopened the 98,333-byte active body, left both seals and the final action report unchanged, and made no third request: only the initial GET and explicit continuation were served. There are **two retained active bodies** across the preserved root and the new slot (122,940 logical bytes), not three histories or a claim of unbounded reuse. The four deliberately killed *rolling* boundaries below were Linux checks; Android's deliberately killed process was the original pause case.

## What gives the slot authority

At original fixture setup, before **Download selected models** is tapped, a fresh small receipt seals its own qualified identity, the original store's creation record, the original legacy body and receipt, and the legacy writer mutex's change stamp. The original source is independently opened and pinned under its lease. This receipt is charged as retained storage; a missing one is never backfilled. The first enrollment binds the retired foundation (including the original archive/terminal database evidence), that seed receipt, the newly created slot, and the first active pointer. The second issuance binds the original pointer replacement, operation/settlement and retirement issuance to that same root. A renamed original receipt must keep its registered identity; copying its text to a fresh inode does not transfer authority.

The same cooperative admission, original job fence and legacy source lease protect mutations. The slot keeps one reader fence across both generations; a reader holds the actual selected descriptor until its release. **Close** is not **Retire**. Explicit retirement rechecks the durable successor, original and switch witnesses, space qualification, local writer fence, and exclusive reader fence at each existing intent/unlink/final-mark boundary. The existing generation primitive unlinks only the named, originally registered predecessor; no deletion target is supplied by the caller or discovered by scanning. Cold inspection never publishes, settles, retires or repairs a partial namespace.

## Linux regression and process evidence

Nine new real-filesystem/process tests passed, alongside all 121 previous host/observer checks and the separate read-cursor harness. The previous implementation actually failed the new bounded-retention test: it left **[57,391, 98,333]** active across separate follow-on histories instead of retaining only **[98,333]**. A second red check showed that recording the first legacy identity only at new-slot enrollment was too late: an equal-byte replacement before enrollment was accepted. Issuing the legacy witness only during the original fresh seed fixed that case; the replacement now leaves the entire slot uncreated.

Four real writer processes were killed, one at each observed boundary: staged before pointer replacement, committed before settlement, retirement intent, and predecessor unlinked. Two fresh read-only processes at each boundary saw the same state and byte/inode inventories. Only the next explicit action advanced it. A distinct process held the actual old descriptor while the new pointer settled; retirement was refused without mutation. After the reader closed, explicit retirement removed only the old body. Controls also cover receipt, body, current-pointer and same-content replacements, incomplete registration, missing switch ownership, unexpected names, unsupported allocation units, absent identity support and a one-byte-short budget.

One independent Linux measurement on the zero-surcharge test profile:

| Measurement | Entries in slot, including its two outer receipts | Slot-attributed bytes |
|---|---:|---:|
| Before / one byte below minimum | 0 | 0 |
| First active | 8 | 81,920 |
| Both issued; pointer still selected the first | 14 | 204,800 |
| Second active; original reader still held | 13 | 200,704 |
| Released and explicitly retired | 12 | 139,264 |

The fixed charged inputs were 442,368 bytes, including 319,488 for the two calibration specimens and 4,096 for the original legacy witness. Exact synthetic threshold: 34,201,600; 34,201,599 created no slot. The 57,391-byte body (inode 794656 on that disposable run) occupied 61,440 attributed bytes, all of which were released. The final 98,333-byte body retained inode 794662 through the switch and retirement. Total selected allocation finished at 581,632 bytes. This measures selected entries on that host, not the space reserved on a phone.

## Scope

This explicit two-publication grammar does not implement arbitrary future generations, a production garbage collector, or migration of an existing install. Quotas cover only qualified selected entries on the measured 4-KiB ext-family profile; they are not a reservation against concurrent uncooperative writers or filesystem overhead. A crash leaving incomplete evidence intentionally holds rather than guessing. Kernel birth/generation values come from the existing native probe; matching independent inode/UID/byte observations do not constitute an independent generation ioctl. Real catalog transfers, the production Pause button, signer continuity, install-over, ARM64 behavior and physical Galaxy S24 Ultra acceptance are outside this gate.
