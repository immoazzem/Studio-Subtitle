# Can the model origin support a byte-preserving resume?

**Finding, 2026-12-28 UTC:** Exact ranges worked for three sampled models, including a byte beyond the 32-bit signed offset. On two models, however, deliberately stale conditional headers still got a 206. **Do not treat 206 as proof the saved representation is unchanged.** This is a public HTTP observation, not an Android Pause feature.

## Sources and scope

At [product `7d43bd66`](https://github.com/immoazzem/Studio-Subtitle/commit/7d43bd66fe9ba182a44d40bfc32ab6456ca79c71), the normal [Pipeline transfer](../../app/src/main/java/com/studiosubtitle/StudioModelTransfer.kt#L346-L365) uses [speech/detector/timing descriptors](../../app/src/main/java/com/studiosubtitle/StudioJobs.kt#L391-L409), [presets](../../app/src/main/java/com/studiosubtitle/StudioPresets.kt#L10-L57), and [the separate translator](../../app/src/main/java/com/studiosubtitle/StudioTranslationModel.kt#L4-L11). The [combined catalog](../../app/src/main/java/com/studiosubtitle/StudioModelBackup.kt#L15-L16) contains 15 unique files: seven ggerganov Whisper, two Kotoba, and one each for Anime-Whisper, FireRedVAD, WhisperSeg, the Japanese aligner, Qwen ASR and Hy-MT2. Separate Classic preview/bundle and raw GitHub Silero fetches are not these DownloadManager rows and were not tested.

All 15 revision-pinned Hugging Face `/resolve/` URLs returned a **302** on unauthenticated HEAD, followed by **200** on `us.aws.cdn.hf.co`. In every case the resolver's `X-Linked-Size` and quoted `X-Linked-ETag` matched the catalog length and SHA-256 respectively. The final HEAD had the pinned length, identity encoding (absent or identity), `Accept-Ranges: bytes`, and a strong HTTP `ETag` **different** from that SHA. The metadata pin and the transport validator serve different purposes.

## Bounded GET observations

Each attempt started at the canonical URL, requested identity encoding and exactly one byte, and retained the range and condition across the redirect. The client read only after checking status, encoding, strong ETag, exact Content-Range and one-byte length. No body was read on a stale test.

| File (pinned total bytes) | Matching cases | Deliberate mismatch |
|---|---|---|
| FireRedVAD (2,357,952) | 206 for plain byte 0, matching If-Match at 1, matching If-Range at 2 and 8 | Wrong If-Match at 3 and wrong If-Range at 9 **both returned 206** |
| Hy-MT2 Q4_K_M (1,133,080,448) | Same four exact 206s | Same two 206s, not 412 or a full 200 |
| Whisper Large v2 F16 (3,094,623,691) | Matching If-Match: `206`, `Content-Range: bytes 2147483648-2147483648/3094623691` | Not tested |

For example, byte 9 returned `bytes 9-9/2357952` and `bytes 9-9/1133080448` respectively, with the observed current ETag, **not** the intentionally different tag sent. The repeat HEAD/matching If-Range/stale If-Range sequence used three distinct final URLs per model yet returned the same strong ETag for that model. Across 13 bounded GETs, the client read **nine bytes**, retained none, and closed all four stale responses without reading their bodies. No redirect URL or raw validator is recorded here.

## Decision

Keep the [existing Android-owned transfers and Stop recovery](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52168576228) unchanged. In the [proposed app-owned experiment](../superpowers/specs/2026-12-27-model-stop-completed-siblings-design.md), bind the checkpoint to the canonical model, pinned length/hash and **final strong ETag from the response that actually supplied the saved bytes**. Re-resolve on resume. Before appending, compare the returned ETag directly to that saved value and require the exact single 206 range/total, identity encoding and byte count. An absent, weak or changed ETag, 200, or malformed range must leave the checkpoint intact; never consume a full fallback implicitly. Full-file length/SHA verification still gates installation. See [HTTP preconditions](https://www.rfc-editor.org/rfc/rfc9110.html#section-13.1) and [Content-Range](https://www.rfc-editor.org/rfc/rfc9110.html#section-14.4).

Next: use a controlled server that **ignores** a stale condition and returns an otherwise correct 206 with a *different* ETag. Require zero bytes appended before any Android UI work. These samples cover one network path, not other edges, full transfers, model integrity, app restart, device behavior or a working Pause button.
