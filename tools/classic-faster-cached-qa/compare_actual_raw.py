#!/usr/bin/env python3
"""Compare actual host native batch output to pinned Faster-Whisper batched generation.
Uses the *same* verified model and the previously checked neutral two-window input.
No download or fallback; no word timing, subtitle, or stable-ts regrouping claim.
"""
import ast
from dataclasses import dataclass
import hashlib
import importlib.util
import json
from pathlib import Path
import subprocess
import sys
from types import SimpleNamespace
from typing import List, Dict, Optional, Tuple, Union, Iterable
import zlib

import ctranslate2
import numpy as np
import tokenizers

native, model, fixture, up, probe = map(Path,sys.argv[1:])
assert ctranslate2.__version__ == "4.8.3"
def load_python(path, digest, name):
    assert hashlib.sha256(path.read_bytes()).hexdigest()==digest
    spec=importlib.util.spec_from_file_location(name,path)
    module=importlib.util.module_from_spec(spec)
    spec.loader.exec_module(module)
    return module
ft=load_python(up/"feature_extractor.py","e403966dbc592a53695eea2aea24fa60bab50ef6755e0076b311f907be7a397c","pinned_features")
tk=load_python(up/"tokenizer.py","614a96b6a9660096e4f4e9fbe8860cd75ad250dce8e85a847998a3d6d48165d2","pinned_tokenizer")
tr=up/"transcribe.py"
assert hashlib.sha256(tr.read_bytes()).hexdigest()=="5d5ffb00018561d3d529b2c72e1d9f5fff055bea725f3cccc7c6c67f5cc8ffe4"
# Same neutral licensed input and VAD spans independently verified in the earlier input-plan QA.
# Reuse the selected sample ranges, not an invented transcript or a second ASR.
pcm=np.fromfile(fixture,dtype="<f4")
assert hashlib.sha256(fixture.read_bytes()).hexdigest()=="826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd"
original=np.concatenate([part for i in range(6) for part in (pcm,np.zeros(5000+i*1900 if i<5 else 0,dtype=np.float32))])
spans=[(22784,88832),(88832,106240),(106240,150784),(172288,237568),(237568,254976),(254976,299776),
       (322816,389376),(389376,406016),(406016,450304),(475904,541184),(541184,558848),(558848,603392),
       (630528,696832),(696832,713472),(713472,758016),(787200,852480),(852480,870144),(870144,908000)]
packed=[np.concatenate([original[a:b] for a,b in group]) for group in (spans[:11],spans[11:])]
assert [len(x) for x in packed]==[465920,292832]
assert [f"{zlib.crc32(x.astype('<f4').tobytes()):08x}" for x in packed]==["83c99f96","79de648b"]
paths=[Path(f"speech-window-{i}.f32").resolve() for i in range(2)]
for x,path in zip(packed,paths):x.astype("<f4").tofile(path)
# Native owner must consume both prepared windows in one native session/generate.
result=subprocess.run([str(native.resolve()),str(model.resolve()),*map(str,paths)],check=True,text=True,capture_output=True,timeout=600)
native_rows=[json.loads(l) for l in result.stdout.splitlines() if l.startswith("{")]
assert len(native_rows)==2
print("Native raw batch:",json.dumps(native_rows),flush=True)
# Extract and execute actual pinned Python generate_segment_batched and get_prompt/get_suppressed_tokens.
# An instrumented CT2 wrapper captures the underlying raw scores from that exact upstream call.
tree=ast.parse(tr.read_bytes())
def member(cls, name):
    return next(f for f in next(x for x in tree.body if getattr(x,"name",None)==cls).body if getattr(f,"name",None)==name)
suppress=next(x for x in tree.body if getattr(x,"name",None)=="get_suppressed_tokens")
generate=member("BatchedInferencePipeline","generate_segment_batched")
prompt=member("WhisperModel","get_prompt")
ns=dict(np=np,Tokenizer=tk.Tokenizer,Tuple=Tuple,List=List,Optional=Optional,Dict=Dict,Union=Union,Iterable=Iterable,TranscriptionOptions=object)
exec(compile(ast.Module(body=[suppress,generate,prompt],type_ignores=[]),str(tr),"exec"),ns)
tokenizer=tk.Tokenizer(tokenizers.Tokenizer.from_file(str(model/"tokenizer.json")),True,task="transcribe",language="ja")
engine=ctranslate2.models.Whisper(str(model.resolve()),device="cpu",compute_type="int8_float32",intra_threads=4,inter_threads=1)
class Capture:
    def generate(self,*args,**kwargs):
        global raw_scores
        results=engine.generate(*args,**kwargs)
        raw_scores=[r.scores[0] for r in results]
        return results
class Model:
    def __init__(self):
        self.model=Capture()
        self.max_length=448
    get_prompt=ns["get_prompt"]
    def encode(self,features):
        assert features.shape==(2,80,3000)
        return engine.encode(ctranslate2.StorageView.from_array(features),to_cpu=False)
options=SimpleNamespace(initial_prompt=None,hotwords=None,without_timestamps=False,max_new_tokens=None,
                        multilingual=False,beam_size=2,patience=2.,length_penalty=1.,suppress_blank=True,
                        suppress_tokens=ns["get_suppressed_tokens"](tokenizer,[-1]),temperatures=[0.],
                        repetition_penalty=1.,no_repeat_ngram_size=0)
extract=ft.FeatureExtractor(feature_size=80)
features=[]
for x in packed:
    f=extract(x)[...,:-1]
    features.append(np.pad(f,((0,0),(0,3000-f.shape[-1]))))
features=np.stack(features).astype("float32")
_, reference=ns["generate_segment_batched"](SimpleNamespace(model=Model()),features,tokenizer,options)
assert len(reference)==2 and len(raw_scores)==2
print("Pinned Python raw batch:",json.dumps(reference),flush=True)
offset=0
production_ok=True
for i,(n, ref, score, x) in enumerate(zip(native_rows,reference,raw_scores,packed)):
    assert n["offset"]==offset and n["samples"]==len(x)
    assert len(n["tokens"])>0 and any(0<=t<50257 for t in n["tokens"])
    assert not n["capped"]
    same=n["tokens"]==ref["tokens"]
    delta=np.max(np.abs(np.asarray([n["score"],n["avg_logprob"],n["no_speech_prob"]])-
                         np.asarray([score,ref["avg_logprob"],ref["no_speech_prob"]])))
    print(f"production window {i}: IDs_equal={same} native_ids={len(n['tokens'])} oracle_ids={len(ref['tokens'])} score/prob max_delta={delta:.9g}",flush=True)
    production_ok=production_ok and same and delta<=1e-4
    offset+=len(x)

# Keep exact generation settings and model. Compare when both sides see **identical** MEL bytes.
for i,path in enumerate(paths):
    dest=Path(f"native-mel-{i}.bin")
    subprocess.run([str(probe.resolve()),"dump",str(path),str(dest)],check=True)
    native_mel=np.fromfile(dest,dtype="<f4").reshape(80,3000)
    diff=native_mel-features[i]
    assert np.isfinite(native_mel).all()
    print(f"MEL window {i}: equal_values={(diff==0).sum()}/{diff.size}, max_delta={np.max(np.abs(diff)):.9g}",flush=True)
frozen=Path("frozen-upstream-mel.f32").resolve()
features.astype("<f4",copy=False).tofile(frozen)
# Source model ownership is sequential: don't load two 3GiB-class instances at once.
del engine
import gc
gc.collect()
p=subprocess.run([str(probe.resolve()),"generate",str(model.resolve()),str(frozen)],check=True,text=True,capture_output=True,timeout=600)
rows=[json.loads(l) for l in p.stdout.splitlines() if l.startswith("{")]
assert len(rows)==2
frozen_ok=True
for i,(n,ref,score) in enumerate(zip(rows,reference,raw_scores)):
    equal=n["tokens"]==ref["tokens"]
    delta=np.max(np.abs(np.asarray([n["score"],n["no_speech_prob"]])-np.asarray([score,ref["no_speech_prob"]])))
    print(f"frozen-MEL window {i}: IDs_equal={equal} native_ids={len(n['tokens'])} oracle_ids={len(ref['tokens'])} score/prob max_delta={delta:.9g}",flush=True)
    frozen_ok=frozen_ok and equal and delta<=1e-4
print(f"FASTER_FROZEN_MEL_CONTROL: {'MATCH' if frozen_ok else 'MISMATCH'}",flush=True)
assert frozen_ok,"Same-input CT2 generation control failed"
if not production_ok:
    raise AssertionError("Production PCM→native batch remains non-equivalent; no transcription parity. Do not widen tolerance.")
print(f"FASTER_ACTUAL_RAW_BATCH_PARITY: 2 windows, {offset} packed samples, {sum(len(n['tokens']) for n in native_rows)} exact generated IDs")
