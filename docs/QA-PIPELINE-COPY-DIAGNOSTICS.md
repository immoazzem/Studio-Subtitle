# Copy debug log: local file failures on Android

On this QA branch, **Pipeline → Copy debug log** is in the header whether or not a job is running. Queue, Stats and Job details still use the same copy action. Copying puts text on the ordinary Android clipboard; it does not send a report anywhere.

## What the report retains

A local file operation that throws records its fixed operation label, elapsed time and a fixed error category. For example, a rejected project document can appear as **Restoring subtitle project / Failed: IOException**. The provider's exception message, cause, file name, URI, path and subtitle text are not inputs to this record. Unknown exception types become **Exception**, not provider-supplied class names. This is independent of the message displayed privately in the app.

Only the latest such local failure is kept. It is appended to the preceding pipeline report rather than replacing that run's stages, and the recorder makes a synchronous write to private app storage before the local error is shown. Successfully opening a file leaves both records alone. Starting a new background job, including a model download, replaces the old report and clears the stale local failure. Earlier failures that were never recorded by an older build cannot be recovered.

## Witnessed Android regression and correction

Base: [atomic media result proof](https://github.com/immoazzem/Studio-Subtitle/commit/cc8a0f0fc609f34495723d1df9c76f0a8d54d6f8). Branch: `qa/pipeline-copy-diagnostics`.

- **Red:** [test-only 26ea34ac](https://github.com/immoazzem/Studio-Subtitle/commit/26ea34ac921221d06f3edeecb67165243071e4f2), [job 160491667694](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51909633533/job/160491667694). With the unchanged app, Android Files returned the intentionally invalid fixture and the app rejected it. The existing Queue clipboard report omitted the failed operation. The two Pipeline checks could not find a displayed Copy action.
- **First green:** [b3be0663](https://github.com/immoazzem/Studio-Subtitle/commit/b3be06631c15ccaedadb71c32c7ee46ac83293e9), [job 160494068230](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51910385134/job/160494068230). Each copy test clears the emulator clipboard first, so an older clipboard value cannot pass.
- **Final tested revision:** [7d50d82f0376b95b8f3f4c8038226d293a5754b5](https://github.com/immoazzem/Studio-Subtitle/commit/7d50d82f0376b95b8f3f4c8038226d293a5754b5), [CI 51910602196 / job 160494755479](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51910602196/job/160494755479). The final test also keeps unexpected clip labels, URIs and in-memory error messages out of its JUnit failure text. Three device scenarios passed. The full host-unit suite reported **336 total: 335 passed, 1 skipped, 0 failures or errors**. Debug lint and app/instrumentation assembly passed.

| Case | What was actually verified |
| --- | --- |
| Real picker → existing Queue copy | **Export → Restore project backup** used Android Files to select a neutral invalid document. No project was created. **Queue → Copy debug log** placed one text item on the real foreground Android clipboard: the restore action, elapsed time and IOException category were present, with no raw exception message, fixture name, URI or content. |
| Fresh process → Pipeline copy | After an explicit force-stop, a new Activity/process had no in-memory error. **Pipeline → Copy debug log** still returned the stored failure. The test cleared the clipboard before tapping. |
| Android file error, earlier pipeline and successful import | The real model-restore worker produced a background report without downloading a model. A missing local subtitle input then produced a real Android FileNotFoundException whose UI error state contained the synthetic file name. Pipeline retained the earlier stages and new failure on the clipboard without that name, path or message. A valid synthetic subtitle import did not replace the report or add the caption. These worker inputs were arranged through the app view model; the copy actions used the actual Pipeline UI and ClipboardManager. |

## Limits

This verifies the shared local file-work exception path on a **debug API 35 x86_64 emulator** with neutral test fixtures, not every message the app can display. For example, the editor's separate cue-save/autosave handlers and the English-sidecar read warning catch failures outside this path. Disk-full durability, physical S24 behavior, visual layout at all font sizes, native inference and release signing were not tested here. No user media, credentials, large model, new app permission or account setting changes, merge, release or deployment.
