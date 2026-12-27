"""Prepare only the disposable debug x86_64 build. Never modify app source in the published commit."""
import hashlib
import os
import re
from pathlib import Path

modes = {
    "refs/heads/qa/cumulative-spoken-files-release": [("speech", "whisper-turbo-q8.bin"), ("vad", "firered-vad.gguf")],
    "refs/heads/qa/crispasr-exact-lone-cues": [("speech", "whisper-turbo-q8.bin"), ("vad", "firered-vad.gguf")],
    "refs/heads/qa/crispasr-within-cue-repetition": [("speech", "whisper-turbo-q8.bin"), ("vad", "firered-vad.gguf")],
    "refs/heads/qa/crispasr-cross-group-duplicates": [("speech", "whisper-turbo-q8.bin"), ("vad", "firered-vad.gguf")],
    "refs/heads/qa/crispasr-spoken-cue-timing": [("speech", "whisper-turbo-q8.bin"), ("vad", "firered-vad.gguf")],
    "refs/heads/qa/pipeline-live-cues": [("speech", "whisper-turbo-q8.bin"), ("vad", "firered-vad.gguf")],
    "refs/heads/qa/atomic-media-result": [("speech", "whisper-turbo-q8.bin"), ("vad", "firered-vad.gguf")],
    "refs/heads/qa/queue-process-recovery": [("speech", "whisper-turbo-q8.bin"), ("vad", "firered-vad.gguf")],
    # Keep the production FireRed descriptor and bytes; only the unused ASR is a placeholder.
    "refs/heads/qa/no-speech-recovery": [("speech", "whisper-turbo-q8.bin")],
}
mode = modes.get(os.getenv("GITHUB_REF"))
if os.getenv("GITHUB_ACTIONS") != "true" or mode is None:
    raise SystemExit("Only for the isolated Pipeline and recovery QA workflows")
src = Path("app/src/main/java/com/studiosubtitle/StudioJobs.kt")
source = src.read_text()
for key, name in mode:
    data = name.encode("ascii")
    pattern = rf'(val {key} = Model\("{re.escape(name)}",\s*)"(https://huggingface\.co/[^"]+)",\s*\d+, "[a-f0-9]{{64}}"\)'
    source, n = re.subn(pattern, rf'\g<1>"https://fixture.invalid/{key}", {len(data)}, "{hashlib.sha256(data).hexdigest()}")', source)
    if n != 1:
        raise SystemExit(f"Expected exactly one {key} descriptor")
src.write_text(source)
