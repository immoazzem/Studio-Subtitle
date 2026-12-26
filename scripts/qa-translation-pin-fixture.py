#!/usr/bin/env python3
"""Substitute only a neutral descriptor in a disposable instrumented checkout."""
import hashlib, os
from pathlib import Path
if os.getenv('GITHUB_ACTIONS') != 'true' or os.getenv('GITHUB_REF') != 'refs/heads/qa/translation-model-readiness':
    raise SystemExit('Only for this isolated public QA branch')
p=Path('app/src/main/java/com/studiosubtitle/StudioTranslationModel.kt')
s=p.read_text()
original='https://huggingface.co/tencent/Hy-MT2-1.8B-GGUF/resolve/6c541cd9ceb0f6ae60efb2c29fb597a498203db1/Hy-MT2-1.8B-Q4_K_M.gguf'
data=bytearray((17*i+29)&255 for i in range(524319)); data[:24]=b'GGUF'+(3).to_bytes(4,'little')+bytes(16)
for old,new in [(original,'http://127.0.0.1:38373/translator.gguf'),('1133080448',str(len(data))),('dc5f44fcf1fa496ee7ad725982c0c8c553a4de00259b53af84c4b89fb0c06699',hashlib.sha256(data).hexdigest())]:
    assert s.count(old)==1; s=s.replace(old,new)
p.write_text(s)
folder=Path(os.environ['RUNNER_TEMP'])/'studio-translation-http'
folder.mkdir(); (folder/'translator.gguf').write_bytes(data)
root=Path('app/src/debug'); manifest=root/'AndroidManifest.xml'; config=root/'res/xml/qa_translation_loopback.xml'
assert not manifest.exists() and not config.exists()
manifest.write_text('<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application android:networkSecurityConfig="@xml/qa_translation_loopback"/></manifest>')
config.parent.mkdir(exist_ok=True,parents=True); config.write_text('<network-security-config><base-config cleartextTrafficPermitted="false"/><domain-config cleartextTrafficPermitted="true"><domain>127.0.0.1</domain></domain-config></network-security-config>')
