"""Data-only catalog substitution for an ephemeral export test. No models or native calls."""
import hashlib
import os
from pathlib import Path
import re
import wave

assert os.environ.get("GITHUB_ACTIONS") == "true"
assert os.environ.get("GITHUB_REPOSITORY") == "immoazzem/Studio-Subtitle"
assert os.environ.get("GITHUB_REF") in {
    "refs/heads/qa/saved-track-export-picker",
    "refs/heads/qa/export-target-accessibility",
}
src = Path("app/src/main/java/com/studiosubtitle")
def replace_pin(file, declaration, body, label):
    path = src / file
    original = path.read_text()
    fixture = '"https://fixture.invalid/export-' + label + '", ' + str(len(body)) + ', "' + hashlib.sha256(body).hexdigest() + '")'
    output, count = re.subn(declaration, lambda m: m[1] + fixture, original)
    assert count == 1, (file, count)
    path.write_text(output)
replace_pin("StudioJobs.kt",
            r'(val whisperSeg = Model\("whisperseg-ja-asmr\.onnx",\s*)"https://[^"]+",\s*119137398, "[a-f0-9]{64}"\)',
            b"neutral export detector fixture", "detector")
replace_pin("StudioPresets.kt",
            r'(private fun animeModel\(\) = StudioModels\.Model\(\s*"ggml-anime-whisper-q5_0\.bin",\s*)"https://[^"]+",\s*537819875, "[a-f0-9]{64}"\s*\)',
            b"neutral export generator fixture", "generator")
# The saved neutral video fixture's verified cache contains 16,384 samples of mono silence.
# Stage only audio bytes; no media worker/decoder needs to run to recreate the export precondition.
wav = Path("app/src/androidTest/assets/post-refusal-silence.wav")
assert not wav.exists()
with wave.open(str(wav), "wb") as out:
    out.setparams((1,2,16000,0,"NONE","not compressed")); out.writeframes(bytes(32768))
print("Seeded private WAV:", len(wav.read_bytes()), hashlib.sha256(wav.read_bytes()).hexdigest())
