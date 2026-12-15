# Galaxy S24 Ultra acceptance

Use recordings you have permission to process. A short Japanese voice clip with silence between two speakers and a longer local video with known cue times work well.

1. **Install and first run:** Install the arm64 APK. Download models in the app; confirm failures such as losing Wi-Fi don't turn into a ready state. Observe free storage before and after.
2. **Offline Japanese SRT:** Turn on airplane mode. Pick a local 48 kHz stereo MP4. Verify speech late in the file remains in sync. Repeat with a file containing a media timestamp gap, a long clip and an audio-only input. Try a silent file separately: no captions is not the same as a successful speech result.
3. **Recovery:** After extraction finishes but while recognition is running, force-stop the app using Android Settings. Reopen Recent Projects and tap Use saved audio; the extraction stage must be skipped. Separately force-stop during extraction: the next run must start extraction again and never treat a partial file as complete. Reimport changed media and select a different track to check no wrong WAV is reused.
4. **Save audio:** Use Save audio and open the WAV outside the app. Use Audio → Subtitles on that saved file. Verify the WAV is mono 16 kHz PCM16, not merely labeled that way. Clear recovery audio and verify the exported WAV and subtitle edits are still present.
5. **Editor/export:** Seek by tapping a cue and by scrubbing. Change Japanese text and times, split, merge and undo. Reopen and confirm edits survived. Export SRT and open it in a separate player.
6. **Performance:** Turn on Stats and process the long clip. Record elapsed time, app memory, battery decline and thermal status. Measure twice, cold and warm. Verify that enabling the overlay does not materially slow the job.
7. **Parity baseline:** Compare cue boundaries, missing/repeated text, Japanese character error, and elapsed time against the upstream desktop Whisper-Turbo-CrispASR path with identical media and matching model files. Report differences rather than changing thresholds blindly.
