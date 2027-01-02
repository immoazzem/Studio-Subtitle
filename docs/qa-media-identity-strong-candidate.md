# Strong media identity: isolated candidate gate

**Host candidate GREEN (17/17); product behavior remains RED until deliberate migration/integration.** This is not a shipping change or migration approval.

- Original corrected product `acd69c8230c536357c2a3770d61dbe64054e4865`, app tree `9899ebd00b7f46bf803b10e87d4fa1b826a61280`. [Prior confirmed RED](https://github.com/immoazzem/Studio-Subtitle/blob/2cb6558fe9051ae9b154f2537cd733fc77ce54d6/docs/qa-media-fingerprint-unreported-modification.md): run 53278732019/job164996271684, 5/9 passed; equal-length media change outside sampled head/tail reuses old identity.
- Candidate branch `qa/media-identity-strong-candidate`, tested `164739e91476ee2ee0a6454a263bbf9d4290c6ae`, app tree `df0e6ef8b9a395a9b72ae7a472cd9e6cfc75627e`. [Run 53284975607/job 165016141857](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53284975607/job/165016141857), one standard public Ubuntu runner, 2027-01-02 10:31 UTC. Preinstalled Kotlin 2.4.21 / JRE 17.0.21.1 only, no Gradle/SDK/model/native/dependency download, zero artifacts.
- Exactly four candidate files (workflow, Kotlin host test, new `StudioMediaIdentity.kt`, isolated `StudioStore.candidateFingerprint` seam and mechanical extraction of the existing sample calculation into a private method). Runner asserted the existing sample algorithm body and the source outside this section byte-identical. Actual picker and batch still call the old `fingerprint`; actual history open still calls `showProject`. Existing batch skip guard is unchanged. The new seam is not called. No source/application release, no merge.

## 17 independent host assertions

Actual candidate Kotlin helper and exact extracted candidate/legacy Store seam compiled and ran against synthetic provider/descriptor/stream adapters. No Android runtime. **17 passed, zero failed; descriptors opened 23, closed 23.** No other tests claimed.

1. Different 196,608-byte media with a single unsampled-middle change differentiates when modification token is absent, zero, nonnumeric or negative; independent SHA-256 matches exact full bytes.
2. Identical content remains stable across those metadata variants, including unknown lengths.
3. Positive modification token follows exact original sampled identity and distinguishes changed timestamp.
4. Short complete content hashes exactly but deliberately gets a versioned, non-aliasing key; old IDs are not auto-associated.
5. Explicit descriptor offset plus length covers only selected slice; adjacent bytes preserved.
6. Nonseekable bounded slice reads exactly its length, not neighbor.
7. Nonseekable unknown-length stream reads to EOF, with monotonic progress and independently checked hash.
8. Unknown stream cap fails closed with exactly 10,000 bytes read, no read beyond the cap.
9. Premature EOF rejects both explicit slice and claimed whole content.
10. A claimed whole-stream length rejects extra content after length (one sentinel byte read, 1,001 B).
11. Empty explicit slice hashes empty bytes without reading adjacent bytes.
12. Inconsistent known whole size and unknown-length nonzero offset reject.
13. Synthetic provider I/O failure and a zero-progress read reject.
14. Cancellation before opening and at read/chunk progress boundary returns no identity, descriptors close.
15. Cancellation after last byte rejects outcome.
16. Missing provider descriptor rejects.
17. Old project metadata, edited cues, raw SRT, English and cached WAV sentinels all preserved byte-for-byte. Same/new strong IDs are distinct from legacy; no new track/WAV exists. This exercises path addressing/read-only identity, not actual history UI.

## Migration and integration boundaries

The candidate uses a versioned, length-delimited URI plus complete content SHA-256 and bytes for unusable modification tokens. New strong keys are intentionally distinct from old weak keys, including small files, because historical metadata alone cannot prove past complete source bytes. The helper has no file publication, record movement/deletion, cue association, or cache overwrite operation. Positive timestamps retain the existing sampler for this bounded candidate, not a guarantee that provider timestamps cannot go stale.

Unknown-length streams require a caller-selected positive limit; EOF must be observed strictly before the limit (conservative rejection at the limit). Explicit slices are bounded by declared length; whole streams confirm EOF with one sentinel read. Android's real `AssetFileDescriptor` semantics, pipes, provider length quirks, source mutation during the read, very large media performance, blocked I/O cancellation (checks are cooperative, not guaranteed to interrupt a blocked provider), and production Kotlin 2.0.21/AGP compilation are not qualified.

Before integration: make picker/batch use the candidate only within cancellable IO work; define actual large stream limits/progress with user-facing feedback; choose a safe versioned history policy for legacy records (no implicit migration or auto reuse; preserve metadata/tracks/cache/exports and show explicit old/new choices when equivalence cannot be established). Verify history reopens and exports existing records, safe original reuse/changed-source separation, and stale playback warning. Real Android providers and lifecycle/cancellation checks remain required. No corrective product behavior is claimed by this host-only checkpoint.
