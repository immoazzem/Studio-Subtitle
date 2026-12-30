# Ordinary cold Pipeline watcher reattaches to one exact retired successor

**Pass for the disposable Android fixture.** Following a literal app-process kill while the successor DownloadManager row was still receiving, ordinary launch of MainActivity and a tap on the Pipeline tab automatically restored the actual ViewModel watcher. No positive direct test fetch was used in the cold Activity case. A competing exact observer and stale lease/grant were refused. The same external HTTP socket completed one exact 4 MiB installation. This does not enable shipping Pause or mixed routing.

[One standard public run 52844479659 / job 163586157408](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52844479659/job/163586157408) tested [04e249df6c0e99cd9a0c2726fb468a0e70f97699](https://github.com/immoazzem/Studio-Subtitle/commit/04e249df6c0e99cd9a0c2726fb468a0e70f97699) on branch `qa/rolling-successor-auto-watcher`, based on [the previous direct cold continuation proof](https://github.com/immoazzem/Studio-Subtitle/blob/fb1c732bdc954d60e05045347274b78bf5c21c25/docs/qa/rolling-successor-cold-continuation.md). Tested tree `acf3a0c2985c2ca4e8a66b77e7fd83303736ccda`; tracked app tree `c67ceffde6d6ec1efd71b53e940eca825a5bc9ec` unchanged. Android API35/x86_64, no retry, artifacts, release or deployment.

## Actual ordinary UI and original provider identity

The retained neutral initial enqueue produced one positive Android DownloadManager row **11**, token `52072b31-4e35-44b6-b5cc-e58b907de897`. The external runner-hosted peer offered exactly **589,824 bytes** and withheld the rest.

| Boundary | Default app PID | Independent native reader PID | OS row count | Actual R prefix | Stage dev:ino |
|---|---:|---:|---:|---:|---|
| Before literal process kill | 8109 | 8381 | 73,728 | 589,824 | 43:57491 |
| After literal SIGKILL; no default process | none | 8648 | 73,728 | 589,824 | 43:57491 |
| Before cold Activity, old guard refused | 8706 | 8953 | 73,728 | 589,824 | 43:57491 |
| Actual Pipeline automatically observing; competing and stale observer refused | 8706 | 9280 | 73,728 | 589,824 | 43:57491 |
| After real watcher settlement and final independent install read | none | 9556 | row absent | 4,194,304 | 43:57491 |

Every held independent read saw the logical 4,194,304-byte stage with the exact 589,824 R bytes followed by zeroes, SHA-256 `31cc230dba7c1f369e194ce6e2ed641c7aefffbebc68bc856619fc5599e0d96d`. The issued three-key journal remained on inode `65070:500199` with raw SHA-256 `23ef56cc4bbd40c9a7991a793af41e49b0bd32b474de7f5a93d03d09eeeb2557`. The counter is not the durable byte prefix.

Before Activity the test did not access the lazy ViewModel; it exercised a read-only grant then released it, as well as the still-refused legacy continue-only path. Subsequently the sole positive cold entry was **MainActivity launch → Pipeline**. Actual Compose showed **Downloading qa-retirement-provider** and **Stop downloads**, with actual ViewModel state `downloading=true`, progress **0.017578125** (73,728/4,194,304). Actual final ViewModel trace:

1. Checking model downloads
2. Downloading qa-retirement-provider
3. Verifying qa-retirement-provider
4. qa-retirement-provider is ready
5. Download tracking ended

The final state had `downloading=false`, no error, and Stop downloads no longer displayed. The independent host verified the UI evidence before releasing the held body. After release the same connection supplied the other 3,604,480 bytes. The successor remained **one TCP connection, one GET, no Range/reconnect/second enqueue**. The final independent reader saw exact 4,194,304 bytes on the original stage inode, SHA-256 `342928e7f6607489ad263aa27da11204fabc837f9a545cdf2cf7c3679ae900ef`; row, staging name, and journal cleared.

## Exact observer authority and refusal controls

The source injection changes only the disposable restore catalog for the fixed synthetic model, and the existing ViewModel's continue-only call selection. It retains real Activity/UI, actual init watcher, progress, verification, publication and settlement. The candidate cannot enqueue, observe a different pin, broaden legacy continuation, or use an ambiguous PREPARING row. The short old retirement proof revalidates under admission before binding the exclusive observer lease.

The singleton lease is required before admission. Each grant binds the exact lease instance, selected row ID, canonical token, fixed model pin/source, URI and description, canonical volume/directory and stage device/inode, full raw journal SHA-256 plus physical identity/time/mode, and full owner/permit/decision fingerprints. Every observation iteration and immediate prepublication boundary requalifies that exact bound grant. A changed identity or verification failure on this candidate throws a held refusal; it does not enter ordinary failed-row cleanup. In the actual Android case, wrong row and wrong token were refused against a genuine prior grant, stale prior lease could neither release the active watcher nor validate its old grant, and the competing exact continue-only observer was refused while the genuine automatic watcher remained active. Wrong pin/flag, normal duplicate transfer, and original app-owned writer/claim controls also refused. None of the negatives created another request or touched the held journal.

Original generation `2d71615c-6ef6-443c-a3f1-2e43fea1223f`, SQLite `65070:499798`, owner `65070:499964`, bank body inode 500263, retirement permit `65070:500071` and decision `65070:500070` stayed identical at the independently sampled successor boundaries. After each short read-only qualification the original job fence `65070:499966` and bank fence `65070:500266` independently probed FREE. No original transfer writer/consumer was readmitted. Eighteen independent quiet model/provider inventories, five with no default PID, retained the prior owner/retirement, app-owned Pause 8,193/24,607-byte, native Stop, and crash controls.

**Accounting:** 134/134 focused host checks (122 retained unchanged checks, four updated wiring checks, eight new independent watcher oracle checks), product 341 passed/one skipped, two normal Android instrumentation passes and five intentional literal process deaths; scenario and emulator cleanup exit 0; zero hosted artifacts.

**Next bounded gate:** separately exercise an actual enqueue-to-positive-ID persistence crash (durable PREPARING journal plus already-issued real OS row), requiring automatic cold Pipeline qualification to recover only the same exact row/token/URI/stage without enqueue, reject ambiguity, then verify final bytes. The present automatic gate admits a sole already-issued positive row on a live uninterrupted network socket. It is not yet proof of that ambiguous PREPARING crash, network disconnect/Range continuation, provider process death, a broader multi-model catalog, signed/data-preserving installation, trained model operation or physical S24 behavior. Shipping manual byte-preserving Pause remains off.
