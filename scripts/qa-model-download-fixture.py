#!/usr/bin/env python3
"""Only in the disposable instrumentation checkout: replace two catalog data records, not any executable controller."""
import hashlib
import os
import re
from pathlib import Path

if os.environ.get('GITHUB_ACTIONS') != 'true' or os.environ.get('GITHUB_REF') != 'refs/heads/qa/model-download-stop':
    raise SystemExit('Only for the isolated public Android QA workflow')
src = Path('app/src/main/java/com/studiosubtitle/StudioJobs.kt')
s = src.read_text()
for key, name, byte in [('speech', 'whisper-turbo-q8.bin', b'S'), ('vad', 'firered-vad.gguf', b'V')]:
    size = 4 * 1024 * 1024
    sha = hashlib.sha256(byte * size).hexdigest()
    pattern = rf'(val {key} = Model\("{re.escape(name)}",\s*)"(https://huggingface\.co/[^"]+)",\s*[0-9]+, "[a-f0-9]{{64}}"\)'
    s, n = re.subn(pattern, rf'\g<1>"http://127.0.0.1:37371/{key}", {size}, "{sha}")', s)
    if n != 1:
        raise SystemExit(f'Expected exactly one pinned {key} descriptor')
src.write_text(s)
# No extra permission or change of device settings. Only loopback is allowed for HTTP in this throwaway debug APK.
root = Path('app/src/debug')
manifest = root / 'AndroidManifest.xml'
config = root / 'res/xml/qa_loopback_network.xml'
assert not manifest.exists() and not config.exists()
manifest.write_text('<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application android:networkSecurityConfig="@xml/qa_loopback_network"/></manifest>')
config.parent.mkdir(exist_ok=True, parents=True)
config.write_text('<network-security-config><base-config cleartextTrafficPermitted="false"/><domain-config cleartextTrafficPermitted="true"><domain>127.0.0.1</domain></domain-config></network-security-config>')
