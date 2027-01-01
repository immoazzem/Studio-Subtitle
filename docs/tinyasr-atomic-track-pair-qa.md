# Recognition track-pair publication: host process-kill gate

**Scope:** edited Japanese cues and raw recognizer SRT from an ordinary or queued rerun must become current together. A later manual edit is allowed to differ from raw. A process killed at the publication boundary must not expose the silent mixed pair seen in [the original red witness](tinyasr-track-publication-boundary-qa.md).

- Branch: `qa/tinyasr-atomic-track-pair`. Original product: `ce806c105ec622ccf80dca42595801b6d30629a0`; red diagnostic tested `0c338b9987346011b09f29042a905a51eee760e6`, proof `8e3074b99cd23adca2dcd4e0d724a3c295a859bc`.
- Corrective product: [b94cedf8f94fc4ae50d878132894b3607590b064](https://github.com/immoazzem/Studio-Subtitle/commit/b94cedf8f94fc4ae50d878132894b3607590b064). Only `StudioJobs.kt` changed in the app. Exact app tree: `df314196dc728091196af001fd2f9ba436e913c4`.
- Tested commit: [27414e8d3eecd0c338068248a0bee931fc2307d8](https://github.com/immoazzem/Studio-Subtitle/commit/27414e8d3eecd0c338068248a0bee931fc2307d8), repository tree `c3024bb2933011e8a4c742158c22eaef532bff44`. [Workflow run 53126328850, job 164512660298](https://github.com/immoazzem/Studio-Subtitle/actions/runs/53126328850/job/164512660298). The documentation commit containing this report is not a different product.

## Publication and compatibility

The [store](https://github.com/immoazzem/Studio-Subtitle/blob/b94cedf8f94fc4ae50d878132894b3607590b064/app/src/main/java/com/studiosubtitle/StudioJobs.kt#L112-L251) finishes both UTF-8 files in the inactive private slot. File data is synced. A final cancellation check precedes one same-directory, required atomic move of the one-byte selector. A failed staging operation or a stop before the selector changes leaves the old pair active. There is no copy/delete fallback. All stores in the app process share the lock; project opening pins one selection for cues and presence. The export and cleanup paths open the selected raw file under that lock, so reusing a slot cannot change an already-open descriptor.

Without a selector, existing `.cues` and `.raw-ja.srt` files remain readable; merely opening a legacy project doesn't convert it. Versioned active selections with malformed selectors or missing required files fail closed instead of silently substituting an older track. Later autosave updates only edited cues; raw remains the recognizer result. English retains its original source fingerprint and becomes stale if appropriate. Empty raw is explicitly saved in its slot, never substituted from a prior run.

This is an **older-project → newer-app** read guarantee, not a downgrade migration. Legacy files and at most two fixed private slots may remain. An interrupted fixed-name staging file is ignored, then reused on a future write. No project-export/backup feature was introduced: model backups, audio deletion, external WAVs, manifests and Android auto-backup settings are unchanged.

## Fresh observations

**HOST PASS, attempt 1.** Three verified external process kills and three successful cold-reader JVMs, one uninterrupted application/control test, 4/4 previous host controls, and 148/148 ordinary host tests. Zero failures, errors or skips in the completed test groups. Zero uploaded artifacts. Standard public `ubuntu-24.04` runner.

```text
ACK phase=before writer=2676 candidate=a candidate-edited=3 candidate-raw=3 selector=legacy
KILLED phase=before signal=9 writer=2676 workerExit=137 gradleExit=1
COLD phase=before writer=2676 reader=2865 edited=2 raw=1 englishStale=false preserved=wav,legacy,english,metadata,other
ACK phase=beforeSelected writer=3058 candidate=b candidate-edited=3 candidate-raw=3 selector=a
KILLED phase=beforeSelected signal=9 writer=3058 workerExit=137 gradleExit=1
COLD phase=beforeSelected writer=3058 reader=3243 edited=2 raw=1 englishStale=false preserved=wav,legacy,english,metadata,other
ACK phase=after writer=3436 candidate=b candidate-edited=3 candidate-raw=3 selector=b
KILLED phase=after signal=9 writer=3436 workerExit=137 gradleExit=1
COLD phase=after writer=3436 reader=3642 edited=3 raw=3 englishStale=true preserved=wav,legacy,english,metadata,other
CONTROL normal=3 edited=independent raw=unchanged export=old-open-fd cancel=precommit empty=absent rawOnly=present legacy=import-retained corruption=fail-closed slots=2
Three acknowledged writer kills; three fresh-JVM reopens and an uninterrupted control passed.
Prior notification/recognition-failure controls: [4, 0, 0, 0]
Original-pins ordinary host suite: tests,failures,errors,skips = [148, 0, 0, 0]
```

The three SIGKILLs are deliberately terminated writers, not passing writer tests. Each cold reader constructed a fresh store and opened the project through the normal ViewModel in a different JVM. The before cases observed two old edited cues and one deliberately different old raw cue with English current. The after case observed three new edited and three new raw cues, with prior English correctly stale. All cases retained the original WAV, metadata, English bytes, legacy bytes and unrelated project.

The uninterrupted control ran the normal media action, then the ordinary editor autosave callback. It checked raw export-source bytes and parsed edited SRT, a pinned raw descriptor across slot reuse, abort at the final pre-commit checkpoint, a deterministic filesystem preparation failure, explicit empty raw, raw-only subtitles, legacy subtitle import/reimport, and damaged-selection rejection. The four prior notification/late-failure controls were separately rerun. Full original-pins host-suite results above refer to the original project test sources, not a combined count of the killed and surviving JVMs.

## Limits

The selector and slot file moves were the real Linux JVM filesystem operations; the supervisor intercepted only the exact armed selector rename in the disposable fixture, immediately before the real call or after success but before return. Android shell/legacy AtomicFile behavior, Main dispatcher, and recognizer endpoint were host substitutes; model pins changed only in the disposable focused build. No claim about real recognition accuracy, Android process death, Android provider/file-picker export, S24 hardware or durability across kernel/power loss (the containing directory is not synced). No APK, release, deployment, permission change or main-branch merge.
