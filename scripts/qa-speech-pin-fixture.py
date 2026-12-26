#!/usr/bin/env python3
"""Isolated public Android CI only. No production catalog, model or APK is published."""
import hashlib, os, re
from pathlib import Path
assert os.getenv("GITHUB_ACTIONS")=="true" and os.getenv("GITHUB_REF")=="refs/heads/qa/speech-model-integrity"
p=Path("app/src/main/java/com/studiosubtitle/StudioJobs.kt"); s=p.read_text()
root=Path(os.environ["RUNNER_TEMP"]); web=root/"studio-speech-http"; web.mkdir()
data=bytes((i*13+7)&255 for i in range(393229))
(web/"speech.bin").write_bytes(data)
def replace(old,new):
    global s
    assert s.count(old)==1,old
    s=s.replace(old,new)
replace("https://huggingface.co/ggerganov/whisper.cpp/resolve/5359861c739e955e79d9a303bcbc70fb988958b1/ggml-large-v3-turbo-q8_0.bin","http://127.0.0.1:38375/speech.bin")
replace('874188075, "317eb69c11673c9de1e1f0d459b253999804ec71ac4c23c17ecf5fbe24e259a1"',f'{len(data)}, "{hashlib.sha256(data).hexdigest()}"')
replace("https://huggingface.co/cstr/firered-vad-GGUF/resolve/f965baa5daf11f6dbad5fd10068455666980c717/firered-vad.gguf","http://127.0.0.1:38375/detector.gguf")
p.write_text(s)
d=Path("app/src/debug"); manifest=d/"AndroidManifest.xml"; config=d/"res/xml/qa_speech_loopback.xml"
assert not manifest.exists() and not config.exists()
manifest.write_text('<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application android:networkSecurityConfig="@xml/qa_speech_loopback"/></manifest>')
config.parent.mkdir(exist_ok=True,parents=True); config.write_text('<network-security-config><base-config cleartextTrafficPermitted="false"/><domain-config cleartextTrafficPermitted="true"><domain>127.0.0.1</domain></domain-config></network-security-config>')
