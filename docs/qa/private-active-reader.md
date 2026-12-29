# The active speech reader through a live private-generation switch

A reader already partway through the old model finished the old bytes after an explicit Pipeline publication. A reader opened after the switch finished the new bytes. Both read the same logical input name; neither reopened a model pathname to read the remainder. This passed with either reader finishing first. **This is a disposable debug gate, not a shipping Pause feature or a trained-model inference test.**

- Branch: `qa/private-active-reader`. [Tested commit `e9e6def7daa5b0d7ba357947e3de180b8c3b0d20`](https://github.com/immoazzem/Studio-Subtitle/commit/e9e6def7daa5b0d7ba357947e3de180b8c3b0d20), tree `df95ef7b243deb9d79298bfdcf3907d6fe6e0c60`. [Predecessor and live legacy-admission boundary](https://github.com/immoazzem/Studio-Subtitle/blob/c7bd269b08c1774551143679ef468dcd37913a45/docs/qa/private-generation-store.md).
- [Public Android run 52554510792, job 162605262523](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52554510792/job/162605262523): one standard Ubuntu job, API 35 x86_64, **11 ordinary instrumentation passes plus 5 deliberately SIGKILLed app processes**. All 20 external live reader boundaries checked, 16 distinct app process IDs across two clean scenarios, owned-emulator scenario/cleanup both exited 0. **No uploaded artifacts.**
- Hosted host checks: **54 tests** (9 store, 14 legacy, 5 new Linux reader, 10 original Android-observer controls, 8 new reader-observer controls, 5 supervisor, 3 disposable-wiring), plus a separate split-read cursor harness. The original store failed the new acquisition baseline locally; removing post-acquisition revalidation or verification of the inactive object each caused an independent failing local mutation control.
- The tracked product `app/` tree is still `c67ceffde6d6ec1efd71b53e940eca825a5bc9ec`. Only the disposable debug checkout was patched at build time. The APK check found the actual Studio reader, fixture worker/controller, store and lanes in DEX; all 14 real model-origin literals/prefixes were disabled or removed. No actual model URL was exercised, no signed update was issued, and no user installation was modified.

## Which descriptor was checked?

The two opt-in Pipeline buttons enter the real `StudioSpeechFiles.withModels` call. Under the private store's existing cooperative writer lock, the reader validates the external owner receipt, registered inventory, active pointer, sealed immutable objects and inactive pin. The active asset is opened with the normal no-follow held-file code. The ordinary `VerifiedModelCopy.verify` hashes that specific descriptor; the debug consumer subsequently uses the **same descriptor**, rewound once after verification, to read the first 8,193 bytes and then the remaining 16,414. The normal native-load alias is checked against the same inode, but the consumer does not reopen the alias or model name to get the suffix. No writer lock is kept while the consumer waits.

The host independently read the actual generation objects and metadata outside the app. At each barrier it compared the PID, device/inode, byte counts and observed stream hash with its own file readback. A normal finish also checked the descriptor had closed and the per-reader alias had been removed. The two real full-body SHA-256 values (24,607 synthetic bytes each) were:

- Old: `ed3bab97db97d2cbb6d4df91b9e30980de213d3bf9ea893b177deeca69e20532`
- New: `6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b`

| Actual Pipeline order | Old / new inode (device 65070) | What finished |
| --- | --- | --- |
| A opened old, explicit Publish, B opened new, explicit Settle with both readers paused midstream | 492521 / 492886 | In PID 5880, A finished old while B remained at byte 8,193; B then finished new. Neither model object was deleted or replaced. |
| B opened old before staging, explicit Publish staged and committed the pointer, A opened new | 492509 / 492552 | In PID 7509, A finished new while B remained at byte 8,193; B then finished old. The external owner was still held until later explicit Settle. |

Each scenario included exactly one initial loopback GET and one explicit Resume GET for bytes 8193–24606. Reading, publication, settlement, refusal and cold reopening produced **zero additional model GETs**. Raw readbacks confirmed terminal SQLite content, the synthetic legacy original, both private objects and installed-directory sentinels remained unchanged. Neither generation was advertised as an installed speech or backup model.

## Cold and refusal controls

- An externally confirmed SIGKILL interrupted the paused transfer in each scenario. There was also a kill after durable candidate staging, a kill of an actual old reader held at 8,193 bytes in the staged state (PID 4509), and a kill of an actual new reader held at 8,193 bytes after commit but before settlement (PID 8275).
- In separate fresh processes an unknown extra entry and a sealed but empty `active` pointer each caused **both** reader buttons to refuse. No legacy fallback, implicit repair, publication, deletion or additional GET occurred. The independent driver alone removed/restored its own control objects.
- After explicit settlement, fresh PIDs 6707 and 8666 reopened the new generation and completed the exact body on its original inode. Old FD leases did **not** purport to survive process death.

**Boundary and next step:** the store deliberately retains the predecessor even after all reads close. This proves read continuity, **not** safe garbage collection or bounded storage across repeated large updates. Before treating this as a production download route, test an explicit retirement policy with live/closed readers and interrupted cleanup, without automatically deleting unregistered data. Multi-model snapshot selection, real weight loaders and capacity/performance, power-cut durability, the physical S24 filesystem, and the installed signer/update remain unverified. No catalog/routing, permissions, merge, release or deployment changed.
