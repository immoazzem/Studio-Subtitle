# Studio Subtitle: interruption between edited cues and raw Japanese SRT

**Product invariant: RED on the host.** A killed rerun reopened as new edited cues paired with the previous run’s raw SRT. Both tracks appeared available, with no recovery warning. This is not evidence of partial bytes inside either file, or of an Android kernel/AtomicFile defect. A green CI job means the diagnostic reproduced the split, not that publication is safe.

- Branch: `qa/tinyasr-track-publication-boundary`.
- Exact product baseline: `ce806c105ec622ccf80dca42595801b6d30629a0`; unchanged app tree `b7080decb47428da3ac9eac8d48ae784c11923ae`.
- Tested: [0c338b9987346011b09f29042a905a51eee760e6](https://github.com/immoazzem/Studio-Subtitle/commit/0c338b9987346011b09f29042a905a51eee760e6). [Run 53119622771 / job 164491720311](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53119622771/job/164491720311). This subsequent documentation-only commit records the evidence.

## What happened

1. The ordinary `StudioViewModel.start()` worker ran against neutral audio, a seeded project, a second unrelated project, and a scripted TinyASR recognizer. The original edited and raw tracks differed on purpose: two old edited cues, one old raw cue. The successful new recognition contained three known cues.
2. The production code wrote the edited file, then entered the raw file's `startWrite`. The host AtomicFile adapter published a PID acknowledgement and blocked **before** creating or opening the raw staging file. The external supervisor read both files and verified the new edited text, the unchanged raw bytes, and absence of a raw staging file. It checked the target was the Gradle test worker in the disposable subject and sent SIGKILL through its Linux pidfd. The writer did not complete normally.
3. A separate JVM reopened the same directory via a fresh Store and the ordinary `openProjectById` ViewModel path. It read **three new** edited cues, **one old** raw subtitle, `savedCues=true`, `hasRawJapanese=true`, and no error. Relative to the snapshot of all original app files, only the edited cue file changed. The recovery WAV, raw bytes, project metadata, and unrelated project's cues were unchanged. Reopen did not repair the mismatch.

Verified job output (one intentionally terminated writer; one cold-reader JUnit test, 0 failures, 0 errors, 0 skipped; zero artifacts):

```text
ACK writer=3416 edited=2->3 raw=unchanged rawStage=absent
> Process 'Gradle Test Executor 1' finished with non-zero exit value 137
KILLED signal=9 writer=3416 gradleExit=1
COLD_MIX writer=3416 reader=3606 edited=new:3 raw=old:1 saved=true error=none unchanged=wav,other,raw,metadata
```

## Why it occurs

In [StudioJobs.kt:1022–1027](https://github.com/immoazzem/Studio-Subtitle/blob/ce806c105ec622ccf80dca42595801b6d30629a0/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L1022-L1027), `saveCues` and `saveRawJapanese` are separate publications. [StudioStore:107–175](https://github.com/immoazzem/Studio-Subtitle/blob/ce806c105ec622ccf80dca42595801b6d30629a0/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L107-L175) has per-file AtomicFile writes, not a shared generation. [showProject:412–420](https://github.com/immoazzem/Studio-Subtitle/blob/ce806c105ec622ccf80dca42595801b6d30629a0/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L412-L420) reads the edited cues and checks raw-file presence independently. There is no pair validation or rollback in this path. Raw and edited can legitimately contain different text after editing; comparing their text is **not** a valid fix.

## Scope and next test

Real product path: Kotlin Store/ViewModel, normal worker, subtitle serialization, TinyASR C++ bridge/JNI. Test boundaries: Linux filesystem, JVM Android shell and AtomicFile adapter, substitute fixture hashes in a disposable build, scripted recognizer. No Android OS process, real model, notification delivery, power loss, KVM or S24 test. Nothing shipped or merged.

Next: publish the edited/raw pair under one generation with a single atomic commit point and preserve independent later user edits. Reuse the demonstrated kill window as a regression test: cold reopen must select **both old or both new**, never mixed; an uninterrupted run must still publish both new. Include compatibility with existing saved projects before considering a shipping change.
