# TinyASR: saved tracks survive a late failed rerun on the host

**Passed, host only.** This closes the JVM notification blocker in [the previous gate](tinyasr-vm-failure-host-qa.md). It does not qualify an Android foreground service or an installable app.

- Branch: `qa/tinyasr-vm-notification-adapter`
- Tested commit: [716b6a2ac6a43a486660ec4b635723ee80dd9914](https://github.com/immoazzem/Studio-Subtitle/commit/716b6a2ac6a43a486660ec4b635723ee80dd9914)
- Product baseline: `ce806c105ec622ccf80dca42595801b6d30629a0`; checked-in app tree `b7080decb47428da3ac9eac8d48ae784c11923ae`, verified in the job.
- [Run 53107179785 / job 164452866520](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53107179785/job/164452866520): one standard public Ubuntu 24.04 run. JUnit: 4 tests, 0 failures, 0 errors, 0 skipped. No artifacts. This proof is the subsequent documentation-only commit.

## What was independently observed

The old JVM mock returned null from fluent `Intent.setAction`, aborting all three callers. Its replacement is a minimal Intent carrier on the test classpath and a recording Application. An isolated test, with no VM or worker, set and changed a probe action, verified the same Intent was returned, then called the production notification helper for MEDIA and DOWNLOAD. It received exactly two distinct intents, in order, on the original context and targeting StudioBackgroundService. It did not start the service. The three VM cases were guarded on that isolated result.

Each case then opened a saved neutral audio project, invoked the normal VM `start()` entry point, recorded exactly one MEDIA dispatch on return, and observed two live previews at a controlled native finish barrier. The app's Kotlin engine, C++ bridge/JNI, ViewModel and file-backed StudioStore ran with a scripted recognizer and neutral model fixtures. Only test fixture pins differed in the disposable product source. No weights or private media were used.

| Starting project | Scripted finish | Observed after worker join and fresh ViewModel reopen |
| --- | --- | --- |
| Two edited cues + a different one-cue raw Japanese track | Late overlapping words | No saving stage. Original edited cues and raw SRT survived; host files under filesDir retained bytes and file identities. |
| No edited or raw track | Same late failure | Neither track appeared; no previews became saved cues. |
| Same populated project | Valid finish | Both tracks replaced with the three expected cues; raw SRT and reopened edited cues matched the expected outputs. |

All cases checked recovery WAV bytes, unrelated project cues, and removal of native scratch contents. The final checker matched the distinct printed outcomes from JUnit:

```text
INTENT_GATE fluent=same target=StudioBackgroundService calls=2 actions=MEDIA,DOWNLOAD no_service=true
VM_GATE mode=ok prior=true live=2 refreshed=true stored=3 saved=true
VM_GATE mode=overlap prior=false live=2 refreshed=true stored=0 saved=false
VM_GATE mode=overlap prior=true live=2 refreshed=true stored=2 saved=true
```

## Limits and next check

These are ordinary worker completion and validation-failure paths, not OS kills. Fresh VM means a new instance in the same JVM, not a fresh process. There was no Compose tap, Android service/notification lifecycle, real-model inference or S24 run. Separate edited/raw writes have not been shown atomic across a kill between writes. Next: on a supported Android runner, tap Transcribe again on a saved neutral project and inspect the foreground notification and reopened tracks. Keep interruption-between-writes as a separate gate.
