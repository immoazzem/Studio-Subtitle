# Selected-model storage admission QA

Branch: qa/model-download-storage-preflight. Base proof 7c50b87ba63ba1f3aeae6568cd9324ce89f1daaa. Product change 37a4f4d203f839628931c98fe007e1ca191829dc; tested cumulative 8419ad01072f77c5b54238adbdc849b2036bc4cf.

- [Baseline run 51990269044](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51990269044/job/160746636620): both new Android cases failed; six existing controls passed.
- [Final run 51991188263](https://github.com/immoazzem/Studio-Subtitle/actions/runs/51991188263/job/160749575292): all eight API 35 x86_64 ordinary-app transfer/translation cases passed; host 337 discovered, 336 passed, one skipped, lint and debug/test assembly passed.
- Controlled available-space reading only in the disposable emulator build; two pinned, synthetic 4 MiB localhost assets, real DownloadManager rows, no disk filling or frame-clock override.
- With 39 MiB available, two missing 4 MiB models and 32 MiB reserve: app showed a 1 MiB shortfall, neither GET started, no staged output. Re-entering Pipeline and explicitly retrying at 40 MiB fetched and verified both. An intermediate run passed the retained-row case but did not establish the exact-budget retry; final test observes the actual error, idle state and Android rows.
- With a live, journaled partial 4 MiB speech transfer on the same model volume and 37 MiB available: app refused to enqueue another 4 MiB model, retained the speech row and installed its verified output. No VAD GET. The UI ordinarily disables competing taps during observation; this case explicitly covers a retained legacy row.
- Staging and repair consent are unchanged. The admission estimate includes pending files, remaining reported bytes for live Studio model transfers and 32 MiB headroom; it is a point-in-time check, not a reservation against other apps or subsequent storage changes. No genuine weights, physical-device inference, signed release or main merge.
