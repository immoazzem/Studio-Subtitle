"""Prepare only the disposable debug x86_64 build. Never modify app source in the published commit."""
import hashlib
import os
import re
from pathlib import Path

if os.getenv("GITHUB_ACTIONS") != "true" or os.getenv("GITHUB_REF") != "refs/heads/qa/pipeline-live-cues":
    raise SystemExit("Only for the isolated Pipeline live cues QA workflow")
src = Path("app/src/main/java/com/studiosubtitle/StudioJobs.kt")
source = src.read_text()
for key, name in [("speech", "whisper-turbo-q8.bin"), ("vad", "firered-vad.gguf")]:
    data = name.encode("ascii")
    pattern = rf'(val {key} = Model\("{re.escape(name)}",\s*)"(https://huggingface\.co/[^"]+)",\s*\d+, "[a-f0-9]{{64}}"\)'
    source, n = re.subn(pattern, rf'\g<1>"https://fixture.invalid/{key}", {len(data)}, "{hashlib.sha256(data).hexdigest()}")', source)
    if n != 1:
        raise SystemExit(f"Expected exactly one {key} descriptor")
src.write_text(source)
