# Android private retirement: metadata hard-link denied, identified at exact operation

**Keep the production route unchanged.** The earlier unexplained Android publication failure is now localized to the actual metadata hard-link creation in the retirement diagnostic. The prior [green link-free active-reader gate](https://github.com/immoazzem/Studio-Subtitle/blob/58c4dfdc72c3d80673791c4a120d01322773687e/docs/qa/private-active-reader.md) remains the acceptable boundary. It did not retire its predecessor. This run does not establish retirement or safe production garbage collection.

- Branch `qa/private-retirement-stage-witness`, [tested commit `5dd8f25b6754115bdc5409db4be39b02d96790dd`](https://github.com/immoazzem/Studio-Subtitle/commit/5dd8f25b6754115bdc5409db4be39b02d96790dd), tree `75f9c7e8bb61fb3aa148b5c1d02fc64d6ea6f3e0`, parent `00bd3bb979c110bbeab4b4be0f52a56bffe3f01f` ([previous partial proof](https://github.com/immoazzem/Studio-Subtitle/blob/00bd3bb979c110bbeab4b4be0f52a56bffe3f01f/docs/qa/private-generation-retirement.md)). All 15 changed remote blob SHAs and the tree matched local. The same tracked `app/` tree `c67ceffde6d6ec1efd71b53e940eca825a5bc9ec` was retained. No state-machine change, alternative link method, permission workaround, automatic cleanup or new publication route.
- [Single standard public Ubuntu run 52576442024/job 162681746818](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52576442024/job/162681746818). **89 host tests passed** (all 77 previous, 5 stage trace, 7 failure observer), plus the separate split-read cursor harness. Both disposable APK assemblies and DEX guards passed, including the new exact trace literals, original Android Publish test and actual reader/controller classes (14,122 app DEX definitions; 14 real model-origin literals/prefixes excluded or disabled). **2 Android passes, 1 failed publication test and 1 earlier intentional transfer SIGKILL.** Zero retirement taps, no staged publication acknowledgment/kill. Owned emulator scenario exited 1, cleanup independently exited 0. Zero artifacts uploaded. No second run.

## The actual Android failure (API 35 x86_64)

A fresh real Pipeline used exactly one initial loopback GET and one explicit range-resume GET. Independent SQLite readback observed 8,193 bytes/3 rows before process 2111 was deliberately killed. PID 3312 reopened paused without another GET. PID 3920 resumed to 24,607 bytes/8 rows. The terminal readback and the pre-publication registered base were verified.

The actual Publish button in fresh PID **4169** entered its controller, original owner/lease checks and terminal SQLite recheck. Its instrumented sequence then showed:

```
PUB_LOCKED → PUB_OBSERVED_BASE → PUB_SOURCE_RECHECK → PUB_CAPACITY
PUB_CANDIDATE_BEGIN → PUB_CANDIDATE_VERIFIED
PUB_OPERATION_BEGIN → PUB_OPERATION_WRITTEN
PUB_READY_BEGIN → PUB_READY_WRITTEN
PUB_LINK_BEGIN → PUB_LINK_DENIED → PUB_FAILED
REFUSE=PRE_RENAME_VERIFY TYPE=AccessDeniedException ROOT=AccessDeniedException
PANEL_PRESENT HELD
```

The only filesystem call inside the specific denied phase is `Files.createLink(dir.resolve(WITNESS), dir.resolve(READY))`. The previously verified new bytes and immutable operation/ready files were already created. No `PUB_LINK_CREATED`, issuance, pending-pointer sync or wait acknowledgment occurred. The unchanged assertion `generationPrePointerKill: missing QA candidate waiting before rename` correctly remained red. The failing process's ID was independently matched to the instrumentation log. The precise Android policy layer or kernel errno underlying `AccessDeniedException` was **not** established; no claim about SELinux or a permissions fix is warranted.

The failure observer ran after instrumentation failure, **before emulator teardown**, while the independent origin context was still live. The failed instrumentation process had already exited; this is a retained-file readback, not a concurrent atomic snapshot or a power-loss proof.

| Item | Device / inode | Independent readback |
| --- | --- | --- |
| Registered old model | 65070 / 492142 | 24,607 B, 1 link, exact old SHA-256 `ed3bab97db97d2cbb6d4df91b9e30980de213d3bf9ea893b177deeca69e20532` |
| Created new candidate | 65070 / 492873 | 24,607 B, 1 link, exact new SHA-256 `6f9073902d18081233fe8745c5bb0ae12411ab08988e79dbdd74a4913ed49e1b` |
| Active pointer (unchanged, old) | 65070 / 492145 | 120 B, original identity and bytes |
| Operation receipt | 65070 / 492874 | 261 B, sealed single link |
| Ready receipt, unpaired | 65070 / 492875 | 265 B, sealed single link |
| Original live external owner | 65070 / 492586 | 216 B, exact original identity and bytes |

The complete inventory consisted of **nine known entries, zero unknown**. The six files from the prior registered base (old object, active pointer, two locks, base owner and base creation) all matched their pre-click readbacks. The witness, issuance, pending pointer, retirement intent/final marker and settlement were absent. The independent terminal SQLite readback, legacy fixture, live owner, generation identity and installed sentinels all matched. Wire count stayed **exactly two**. None of the incomplete stage contents was published, adopted, repaired or deleted.

## Diagnostic controls and next design

The four stage assertions that initially failed for absent trace evidence became green with instrumentation only. A separately compiled host copy injected a synthetic access denial at the exact metadata-link call: it emitted the same link-denied boundary, left the six original files intact, retained only the candidate/operation/unpaired ready additions, and refused subsequent cold Inspect, Publish and Retire without mutation. A short input failed earlier at candidate creation, before link; a diagnostic-sink exception did not change publication. The independent observer's seven controls reject malformed/oversized inventories, unknown names, copied or unpaired receipt proof, phase overclaims and unapproved log content. These controls do not independently prove anything about Android's permission mechanism.

**The link requirement itself is now a demonstrated incompatible dependency.** Do not try a different link API, relax checks, or alter Android permissions. The next bounded implementation should omit links altogether:

- Prefer an independently created, private retirement journal with a fixed canonical name under the same cooperative single-writer admission/reader locks. Its authority must be registered before publication, bind the exact job, archived external owner, original terminal generation, predecessor and successor creation identities and their content pins, and survive cold reopen. Do not alter terminal transfer SQLite to create retirement authority. A distinct SQLite journal transaction or an atomic marker rename backed by separately registered qualified creation identity are candidate representations; neither should be adopted merely because its bytes or paths match. Keep the existing readers' shared leases and exclusive retirement fence; never delete an active pathname or unknown object.
- If immutable marker rename is used, do not rely on ctime persisting across rename, nor on dev/inode plus mtime alone. The [earlier bounded private creation-witness diagnostic](https://github.com/immoazzem/Studio-Subtitle/blob/58c4dfdc72c3d80673791c4a120d01322773687e/docs/qa/private-creation-witness.md) distinguished exact recycled Android inode and preserved bytes/tag using kernel generation plus actual birth time on one filesystem; require qualified observation of the original registered object, no fallback to equal bytes, and hold on missing/ambiguous witness. Requalify that witness in the actual disposable Pipeline backend; its availability is not universal. Hold on incomplete prior hard-link staging; don't implicitly convert it into a new journal.
- First demonstrate host refusal for unrelated or recreated journal/receipts, replaced mutexes, mismatched owner/job/generation, unknown inventory, foreign successor and unavailable identity. Then verify the actual link-free Pipeline UI across old-only/both/new-only readers and explicit interrupted intent/unlink/commit; the active object, original legacy, archived owner, terminal SQLite, installed sentinels and exact two GETs must survive. Cold read-only inspection must never advance retirement. Use the bounded failure observer retained here for every red phase.

There was only one Android run in this diagnostic pass. No link-free replacement was claimed or enabled; selecting and proving creation-backed journal authority is separate engineering work. There is no user install, new release APK, real weights or production Pause change. The physical S24 filesystem, signer and repeated large-update capacity remain open.
