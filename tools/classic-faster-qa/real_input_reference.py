#!/usr/bin/env python3
"""Run both exact pinned upstream steps with an actual Silero model and a normalized PCM file.
Usage: python real_input_reference.py pinned-vad.py silero-v6.onnx fixture.f32
Requires NumPy and onnxruntime==1.32.0. Emits input metadata/checksums only, not speech.
"""
import ast
from dataclasses import dataclass
import hashlib
from pathlib import Path
import sys
from typing import Dict, List, Optional, Tuple
import zlib
import numpy as np

vad_py, model, source = map(Path,sys.argv[1:])
assert hashlib.sha256(vad_py.read_bytes()).hexdigest()=="cf788bf47ae41f117020338e4d2a2f041640ae8f6d75cf528c53a6536d55eaeb"
assert hashlib.sha256(model.read_bytes()).hexdigest()=="914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9"
tree=ast.parse(vad_py.read_bytes())
keep={"VadOptions","get_speech_timestamps","collect_chunks","SileroVADModel"}
tree.body=[v for v in tree.body if getattr(v,"name","") in keep]
assert {v.name for v in tree.body}==keep
ns=dict(np=np,dataclass=dataclass,Dict=Dict,List=List,Optional=Optional,Tuple=Tuple)
exec(compile(tree,"pinned-vad.py","exec"),ns)
detector=ns["SileroVADModel"](str(model))
ns["get_vad_model"]=lambda:detector
assert source.stat().st_size in range(4,120*16000*4+1,4)
data=np.fromfile(source,dtype="<f4")
assert np.isfinite(data).all() and np.max(np.abs(data))<=1
spans=ns["get_speech_timestamps"](data,ns["VadOptions"](max_speech_duration_s=30,min_silence_duration_ms=160))
chunks,meta=ns["collect_chunks"](data,spans,max_duration=30)
windows=sum(1 for c in chunks if len(c))
print(f"source={len(data)} retained={sum(len(c) for c in chunks)} windows={windows} batches={(windows+7)//8}")
for c,m in zip(chunks,meta):
    if not len(c): continue
    print(f"{round(m['offset']*16000)}:{len(c)}:{zlib.crc32(c.astype('<f4',copy=False).tobytes()):08x}")
print("spans=",",".join(f"{s['start']}-{s['end']}" for s in spans),sep="")
