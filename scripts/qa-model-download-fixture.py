#!/usr/bin/env python3
"""Only in the disposable instrumentation checkout: replace two catalog data records, not any executable controller."""
import hashlib
import os
import re
from pathlib import Path

if os.environ.get('GITHUB_ACTIONS') != 'true' or os.environ.get('GITHUB_REF') not in ('refs/heads/qa/model-sqlite-chunk-checkpoint','refs/heads/qa/model-owned-generation-checkpoint','refs/heads/qa/model-exclusive-admission','refs/heads/qa/model-pause-android-row-interop','refs/heads/qa/model-download-cold-selection','refs/heads/qa/model-download-foreground-return','refs/heads/qa/model-download-completed-sibling','refs/heads/qa/model-download-stop','refs/heads/qa/model-download-storage-preflight','refs/heads/qa/model-repair-terminal','refs/heads/qa/model-repair-process-recovery'):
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
if os.environ['GITHUB_REF'] in ('refs/heads/qa/model-repair-terminal','refs/heads/qa/model-repair-process-recovery'):
    # The real descriptor stays in source, in ordinary builds and throughout host tests/lint.
    p=Path('app/src/main/java/com/studiosubtitle/StudioTranslationModel.kt')
    old=p.read_text()
    pattern=r'"https://huggingface\.co/[^"]+",\s*1133080448,\s*"[a-f0-9]{64}"'
    payload=b'T'*393229
    text,count=re.subn(pattern, '"http://127.0.0.1:37371/translator", '+str(len(payload))+', "'+hashlib.sha256(payload).hexdigest()+'"',old)
    if count!=1: raise SystemExit('Expected one translation pin')
    p.write_text(text)
# No extra permission or change of device settings. Only loopback is allowed for HTTP in this throwaway debug APK.
root = Path('app/src/debug')
manifest = root / 'AndroidManifest.xml'
config = root / 'res/xml/qa_loopback_network.xml'
assert not manifest.exists() and not config.exists()
manifest.write_text('<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application android:networkSecurityConfig="@xml/qa_loopback_network"/></manifest>')
config.parent.mkdir(exist_ok=True, parents=True)
config.write_text('<network-security-config><base-config cleartextTrafficPermitted="false"/><domain-config cleartextTrafficPermitted="true"><domain>127.0.0.1</domain></domain-config></network-security-config>')
