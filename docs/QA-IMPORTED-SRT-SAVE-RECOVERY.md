# Imported SRT: retrying a failed cue save

**Scope:** the native text-only project opened by **Import SRT**. This QA change shares the verified edit transaction already used in completed media projects. It does not edit or replace the document chosen in Android Files. It does not regenerate raw Japanese, retranslate English, or run audio recognition.

## What to expect

1. Tap a cue, edit its Japanese text and choose **Save cue**. Studio first verifies a private recovery record containing the proposal and its previous revision. The proposal does not become the saved Japanese and does not make English stale until the Japanese has been verified.
2. If writing Japanese fails after that record was verified, Studio offers **Retry save**. The same proposed text can be retried after reopening the project. If the recovery record itself could not be written, the warning instead says the draft is **only in memory**; keep the app open and retry after fixing the storage problem.
3. Retry compares the entire committed Japanese track with the draft's base before writing. It does not replace a different saved revision. A damaged recovery record is not used. **Discard draft** returns to the saved track without rewriting the original or the English sidecar. On success, the same English remains available as the previous translation.

Only the selected cue text changes. Its source label, millisecond endpoints, neighbors and input order stay intact. The media timeline keeps its existing Undo/Redo behavior; this change does not add timeline controls to the SRT screen.

## Android evidence

Cumulative base: [`7b47c45a`](https://github.com/immoazzem/Studio-Subtitle/commit/7b47c45a2df882f8f2d372de459d2d5f7daa1416). Branch: `qa/imported-srt-save-recovery`.

- **Before the fix:** [test-only `90b7be1e`](https://github.com/immoazzem/Studio-Subtitle/commit/90b7be1e93d757e792210fbd11c8b1119e3ceb94), [run 51922058488 / job 160531434103](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51922058488/job/160531434103). The real Files import and Save reached the forced staging failure. The original, raw and saved English/Japanese stayed intact, but the old dialog created no verified restart draft. Cold reopening did not offer Retry. In the separate recovery-storage test, blocking the proposed recovery path had no effect on the old implementation: it changed Japanese instead. Five imported-SRT tests were red, seven existing media-editor tests passed, and the host suite passed 335 with one skip.
- **Tested fix:** [`e482a4e7`](https://github.com/immoazzem/Studio-Subtitle/commit/e482a4e795e57f87a4489ed89a294d697625e4e0), [run 51922819015 / job 160533879499](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51922819015/job/160533879499). All **13/13 completed Android methods passed** (six imported-SRT, seven media), plus the separately witnessed live force-stop. The host suite reported **337 total: 336 passed, one skipped, zero failures/errors**. Debug lint, app assembly and instrumentation assembly passed.

| User boundary | What was checked |
| --- | --- |
| Real import and failed Save | Workspace → Import SRT → Android Files → a neutral UTF-16LE file with a BOM and CRLF → tap cue → Save cue. A nonempty directory at the private AtomicFile staging path causes an actual file write failure. At that point the visible Japanese still matched the saved English; the previous Japanese file, raw import and English file were byte-identical to their pre-edit values. |
| Live process interruption and exact retry | The scenario was repeated and the app force-stopped externally while the verified-draft warning was still visible; the runner confirmed the process disappeared. A fresh process opened the recent project, showed its previously matched pair, and offered Retry. After storage was unblocked, Retry saved the exact two-line proposal. The fixture kept IDs `0009`, `2` in nonchronological source order and intervals 3011–5007 ms, 53–3319 ms. The English file and raw bytes did not change. Another fresh process reopened the verified edit without a retry prompt. |
| Unavailable recovery storage | Blocking the recovery file's own staging path kept the original pair unchanged and produced an explicit memory-only warning. The warning and exact proposal survived Activity recreation in the same process. After removing the obstacle, Retry succeeded. |
| Stale or damaged | A different saved Japanese revision written between the failure and Retry was not overwritten. Explicit discard refreshed from that newer track. Opening a project with a malformed private journal offered no Retry; discard removed the invalid journal without rewriting the tracks. |
| Unchanged provider document and diagnostics | After all scenarios, the runner pulled the SRT that was originally selected in Files and compared it byte-for-byte with the source fixture. The imported write-failure diagnostic contained the fixed operation label without the project name/ID, cue text, URI or private path. The prior media-editor suite separately exercised the actual clipboard button. |

## Limits

Debug Android API 35 **x86_64 emulator** (192 MiB heap growth limit) on a standard public runner, not a physical S24 Ultra or ARM64 Android. The existing English track was seeded using a synthetic fixture and the selected source was a neutral test SRT. There was no user file, model inference, release signing, installation over a user's app, deployment or merge.

The force-stop was at a witnessed failed-save warning, not a power loss during a disk write. An unsent dialog edit, an interrupted not-yet-verified recovery write or a memory-only draft cannot be promised across process death. An independent disk change was tested before a live Retry; cold stale-base recovery was not separately exercised. The device run covered the six imported-SRT and seven existing media-editor methods, not every historical instrumentation suite.
