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

# Keep every installed role small for the selectable-preset routing matrix.
# Each extra fixture is the exact ASCII model basename, so two models cannot share a pin.
from onnx import helper as H, TensorProto as T, checker
tensor=H.make_tensor("fixed_logits",T.FLOAT,[1,1500],[-20.0]*1500)
graph=H.make_graph([H.make_node("Constant",[],["scores"],value=tensor)],"structural_detector",
    [H.make_tensor_value_info("features",T.FLOAT,[1,80,3000])],[H.make_tensor_value_info("scores",T.FLOAT,[1,1500])])
small_onnx=H.make_model(graph,opset_imports=[H.make_opsetid("",13)])
small_onnx.ir_version=8; checker.check_model(small_onnx)
structural=small_onnx.SerializeToString(); (root/"structural-whisperseg.onnx").write_bytes(structural)

presets=Path("app/src/main/java/com/studiosubtitle/StudioPresets.kt")
def small(match):
    name=match.group(2)
    b=structural if name=="whisperseg-ja-asmr.onnx" else name.encode()
    return match.group(1)+str(len(b))+', "'+hashlib.sha256(b).hexdigest()+'")'
for target,expected in [(p,3),(presets,9)]:
    source=target.read_text()
    if target==p:
        pattern=r'(val (?:whisperSeg|japaneseAligner|whisperTimer) = Model\("([^"]+)",\s*"[^"]+",\s*)\d+,\s*"[a-f0-9]{64}"\s*\)'
    else:
        pattern=r'((?:(?:kotoba|whisper)\(\s*|\bModel\(\s*)"([^"]+)",\s*(?:"https://[^"]+",\s*)?)\d+,\s*"[a-f0-9]{64}"\s*\)'
    source,n=re.subn(pattern,small,source)
    assert n==expected,(target,n,expected)
    target.write_text(source)

d=Path("app/src/debug"); manifest=d/"AndroidManifest.xml"; config=d/"res/xml/qa_speech_loopback.xml"
assert not manifest.exists() and not config.exists()
manifest.write_text('<manifest xmlns:android="http://schemas.android.com/apk/res/android"><application android:networkSecurityConfig="@xml/qa_speech_loopback"/></manifest>')
config.parent.mkdir(exist_ok=True,parents=True); config.write_text('<network-security-config><base-config cleartextTrafficPermitted="false"/><domain-config cleartextTrafficPermitted="true"><domain>127.0.0.1</domain></domain-config></network-security-config>')
