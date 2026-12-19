# Offline Balanced subtitle timing check

Use independently timed anchors from a licensed or synthetic Japanese fixture with at least two scenes. Put an anchor near the end of the media to catch scene-local time being used as whole-file time. The app-exported SRT is the input, not an intermediate backend file.

```json
{"duration_ms":93000,"tolerance_ms":500,"anchors":[{"start_ms":2748,"end_ms":6748},{"start_ms":86548,"end_ms":90108}]}
```

The times above demonstrate the format only. Derive the actual anchors and tolerance independently before running the app. The checker rejects an empty, malformed, out-of-range or unordered export and requires consecutive cue numbering and each anchor to match a different cue in order. It prints cue counts and timestamps only, never cue text. It does not measure transcription accuracy or certify device performance.

```sh
python3 verify_balanced_srt.py path/to/export.srt path/to/fixture.json
python3 -m unittest -v
```
