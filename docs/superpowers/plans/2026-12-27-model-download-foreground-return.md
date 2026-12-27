# Warm download-tracker return: implementation plan

Isolated public QA only; no artifacts, publication, paid runner, Android settings/permission changes, production model download, or merge.

- [ ] In `ModelDownloadControlJourneyTest.kt`, drive Home/launcher return after a controlled tracker timeout while keeping the real service/OS transfers and app lifecycle. Cases: active rows and Stop without touching a separately journaled translator; two successful rows awaiting the existing publisher; conflicting local destination and independent valid sibling; earlier real HTTP 404 plus a later healthy sibling across timeout; a timeout delivered as an explicit Stop is admitted.
- [ ] Run new journeys on the unchanged product first. Require failure **after** detachment with real OS IDs, including proof of byte movement or terminal OS success.
- [ ] In `StudioJobs.kt` keep a recovery ticket for a specific timed-out download observer and coordinate Stop/admission. In `MainActivity.kt` observe that ticket only while RESUMED. Use only `watchModels(restore = true)` on the original set; never enqueue on return, touch other system rows, launch a new service or bypass existing storage/repair/pin gates.
- [ ] Gate with the new real-entry tests, the prior eight control cases, unmodified-catalog host tests/lint, and a fresh review. Record exact commit/run/job and facts not tested in a proof note.
