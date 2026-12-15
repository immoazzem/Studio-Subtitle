# Galaxy S24 Ultra acceptance

Use recordings you have permission to process. A short Japanese voice clip with silence between two speakers and a longer local video with known cue times work well.

1. **Install and first run:** Install the arm64 APK. Download models in the app; confirm failures such as losing Wi-Fi don't turn into a ready state. Press Home while the progress notification is moving, lock the screen briefly, reopen the app and check that it reconnects to the same transfer rather than starting again. Repeat with temporarily disabled Wi-Fi. Observe free storage before and after. Test one small and one larger weight option.
2. **Offline Japanese SRT:** Turn on airplane mode. Pick a local 48 kHz stereo MP4. Verify speech late in the file remains in sync. Repeat with a file containing a media timestamp gap, a long clip and an audio-only input. Try a silent file separately: no captions is not the same as a successful speech result.
3. **Recovery:** After extraction finishes but while recognition is running, force-stop the app using Android Settings. Reopen Recent Projects and tap Use saved audio; the extraction stage must be skipped. Separately force-stop during extraction: the next run must start extraction again and never treat a partial file as complete. Reimport changed media and select a different track to check no wrong WAV is reused.
4. **Save audio:** Use Save audio and open the WAV outside the app. Use Audio → Subtitles on that saved file. Verify the WAV is mono 16 kHz PCM16, not merely labeled that way. Clear recovery audio and verify the exported WAV and subtitle edits are still present.
5. **Editor/export:** Seek by tapping a cue and by scrubbing. Change Japanese text and times, split, merge and undo. Reopen and confirm edits survived. On the Galaxy S24 Ultra in portrait, confirm the editor starts with the compact bar and keeps the preview and timeline visible when scrolling the Script, Style, or Animate deck. Confirm Project tools still includes Save audio as WAV, presets, rerun and Stats. Save SRT and open it in a separate player; then share each sidecar format to a local receiving app via Android’s chooser and verify the filename and subtitle contents.
6. **Performance:** Turn on Stats and process the long clip. Record elapsed time, app memory, battery decline and thermal status. Measure twice, cold and warm. Verify that enabling the overlay does not materially slow the job.
7. **Parity baseline:** Compare cue boundaries, missing/repeated text, Japanese character error, and elapsed time against the upstream desktop Whisper-Turbo-CrispASR path with identical media and matching model files. Report differences rather than changing thresholds blindly.

8. **Live job and background progress:** Allow Studio Subtitle notifications, start a fresh video-to-subtitle run, confirm the screen switches from preparation/extraction to speech detection/model load/recognition and saving. Press Home and expand the Studio notification shade; check current stage and per-stage percentage. Tap the notification, verify elapsed/stage history continues, then repeat with model download and with permission denied. Confirm cancellation is acknowledged and keeps completed recovery audio. Test device lock separately; Android's power and foreground service rules still apply.
9. **Raw Japanese + appearance:** Use two passes, export the raw Japanese SRT before and after editing/saving the regular captions, and compare the raw files byte for byte. Ensure raw and edited files have separate names. Open an old project without raw data and check that it does not offer a fake raw export. Change each of the four themes and restart; confirm the app theme persists and caption presets remain unchanged.

10. **Four-tab workspace:** Navigate Studio, Pipeline, Queue and Export. Select a theme and move through each page. Import a clip from Studio, open its editor and check that the compact timeline, editing deck and preview remain reachable in portrait. Verify export choices persist only for the selected project and change project within Export.
11. **Batch queue:** Add at least two short video/audio files, verify ordering, minimize during the first job, pause after the first item, then resume. Stop during a separate job, reopen the app, and retry the interrupted item. Verify successful rows open their actual subtitles. Queue a project with edited captions and confirm the batch preserves those edits. Remove a queued item and verify the original file is untouched. Each video uses its first available audio track; use Studio to select another one.

12. **Short audio regression:** On a cold start select Turbo Q8 and transcribe the same 30-second Japanese clip as before. Record runtime from job start through first completed speech chunk and final SRT. Repeat once warm, then compare to 0.1.5/0.1.6 on the same phone, model, and clip. While working, copy the debug log and ensure it shows timing and duration but no filenames, media, or caption text. Repeat with Anime-Whisper and test Cancel during a native speech chunk; normal Whisper still cancels between chunks.

13. **ChronosJAV preview:** Run both engines on the same short permitted Japanese clip; record download size, elapsed time and RAM. Compare raw and processed subtitles. No cue should move because of Anime's 200 ms model-input silence. Use the documented explicit FireRed desktop comparison, not the stock WhisperSeg route, and report segmentation differences. Confirm model verification, regular Turbo behavior, and that the nonverbal toggle changes final captions only.

### Optional ChronosJAV timing

- Transcribe one Japanese clip using ChronosJAV in VAD-only mode. Save both raw and final SRT.
- Enable **Japanese forced alignment** in Pipeline; confirm the in-app model download verifies the extra 232 MB. Retry after dismissing or backgrounding the app during the download. Run the same clip offline. Confirm the Aligning Japanese subtitles stage in the app and in notifications after pressing Home.
- Check that the raw SRT is byte-identical to the prior run when recognition is deterministic. Final cue starts may move but must stay within their original speech group; cue ends stay fixed. Short or invalid timings must fall back without dropping text. Check the Copy debug log counts and compare peak RAM and temperature on the S24 Ultra.

### Navigation during work and live Japanese preview

- In Pipeline, start a model download. Switch to Studio, Queue and Export and back to Pipeline while the progress strip is active. Each tab should show its own content. Tap **Job details** and then **Back to workspace**; you should return to the same tab and the download should not restart.
- Run a multi-line Japanese file. While it is running, open Studio and check **Live Japanese**, then switch tabs and return. Completed first-pass lines should appear one group at a time. They are a preview, not the cleaned/timed result. After the job, Studio should open the finished Script list. If cleanup removes every line, the app should still offer the Raw Japanese SRT when raw lines exist.

### Offline English subtitles

- Reopen a project with completed Japanese cues and export its Japanese SRT. Try **Translate to English** and confirm the optional model download. Japanese export should still work if you decline.
- After the model verifies, use airplane mode. Translate a short clip with multiple lines including a time, a negated statement, and shared context. Compare the start and end times in both exports and confirm Raw Japanese still exports separately.
- Reopen the project and check **View English** and **Save English SRT**. Edit one Japanese cue and check that the previous English is marked stale rather than replaced. Cancel a retranslation and verify that the previous English is still there.

### Model backup and restore

- In Pipeline, open **Model backups**. Save a small supported file (FireRed is about 2.36 MB) in a new local subfolder such as **Downloads → Studio Models**, then check the original model filename appears in Files. Repeat with a large translator model or the Save all action when there is enough space.
- On a disposable emulator only, clear Studio app data or reinstall. Confirm the backup is still in the shared folder. Use **Restore model files** and verify the restored model is recognized without a network transfer. A same-length file with one corrupt byte must not replace a valid model.
- Cancelling can leave finished files intact. Incomplete files must not be installed and are created under temporary names. If Android kills the app or a provider cannot clean up, delete any leftover model file ending in .partial in the backup folder. Backups contain weight files only, not project records or subtitles.
