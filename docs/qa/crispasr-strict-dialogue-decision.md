# Ordinary Whisper: why the strict desktop list is on hold

**Decision status: no Android product change.** Turbo, Large, and Kotoba still do not run the desktop hallucination list automatically on the editable subtitle track. The strict desktop rule can delete genuine quoted speech or change a meaningful word. Existing raw Japanese tracks, earlier edits, and translations remain untouched by this investigation. The previously implemented [exact lone-cue filter](crispasr-exact-lone-cues.md) is separate and can still omit a standalone acknowledgement.

## What changes when just this stage is switched on?

The [pinned ordinary orchestration](https://github.com/meizhong986/WhisperJAV/blob/18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c/whisperjav/crispasr/cleanup.py#L50-L56) runs: sequential duplicates → hallucination list → repetition → exact nonverbal lines → non-linguistic lines → scene overlap. The [decision job](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52145914224/job/161245382573) ran the original SRT orchestrator twice on each input, changing **only** whether the second stage ran. It verified final text, times, the byte-exact stitched-original copy, and the actual changes written to the upstream artifacts SRT.

- **Five previously observed Android display cues:** all five survived without the list stage; only three survived with it. Strict dropped `「風。」` (1000–1120 ms) and `『雨？』` (1280–1420 ms) as bracketed context. These are exactly the five cues reopened from an ordinary Turbo project in [the earlier API 35 Home → Transcribe saved audio test](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52117189499/job/161153429835). That test used staged VAD and timed recognizer packets, not model inference. This decision probe reused the observed SRT rows, not the emulator or synthetic token edge cases.
- **Eight additional authored SRT-stage controls:** all eight survived without the list. With it, three were deleted and one rewritten (five saved, four trace entries). These are neutral text examples, not an estimate of false-positive frequency in real transcriptions.

| Original | Full bundled strict result |
| --- | --- |
| `お母さん。` (“Mom.”) | Deleted: exact list after punctuation handling. The longer `お母さん、お水をどうぞ。` survived. |
| `笑顔で撮ろう。` | Became `顔で撮ろう。`: the regex removed `笑` inside the word for “smiling face.” |
| `I'm sorry.` | Deleted as a normalized exact entry. The Japanese `すみません、佐藤さん` survived. |
| Unquoted `風。` and `雨？` | Both survived. The quotation marks, not the words, triggered the two deletions above. |
| `ご視聴ありがとうございました。` | Deleted as an exact listed outro. Its text alone does not establish whether it was actually spoken. |

The [probe](../../tools/crisp-lines-qa/dialogue_policy.py) uses immutable v1.10.4 [source/data pins](../../tools/crisp-lines-qa/dialogue-policy-sources.txt), both shipped lists (3,351 unique Japanese entries and 36 regexes), real SRT parsing, the strict default and the actual upstream trace writer. Its only list-acquisition change is to return the bundled JSON instead of contacting the desktop's mutable list/cache. No website list, weights, private media, phone test, or current Android rebuild. Strict reference output is **not** a finding that the text was a hallucination. The reference's stitched-original copy also is not Android's first-pass recognizer-segment SRT.

## Recommendation, not a shipped option

Keep the existing Android display behavior rather than silently enabling this additional stage. If strict comparison is wanted, make it a separately selected export, starting from a copy of the **pre-cleanup stitched display cues** so stage order is correct, with its removal/change report. Preserve raw Japanese, edits and saved English. The existing **Save Cleaned Japanese SRT** action applies the separate Classic Balanced cleanup to raw and is not that ordinary-preset export. Do not claim complete desktop parity, sound-line parity, or a configurable strict export today.

QA-only [source `b3adc62a`](https://github.com/immoazzem/Studio-Subtitle/commit/b3adc62ad8f9a7d45950c350a66d9e805a24b75d) on [`qa/crispasr-strict-dialogue-decision`](https://github.com/immoazzem/Studio-Subtitle/tree/qa/crispasr-strict-dialogue-decision); [CI 52145914224](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52145914224), first attempt, one standard public runner, no published artifacts. Prior Android product remains [`5530d2fa`](https://github.com/immoazzem/Studio-Subtitle/commit/5530d2fa7b67ec19beea562357eb8f575a9e4c51), same product [tested at `1416b815`](https://github.com/immoazzem/Studio-Subtitle/actions/runs/52139428255). No merge, signing, APK, release, deployment, or settings change.
