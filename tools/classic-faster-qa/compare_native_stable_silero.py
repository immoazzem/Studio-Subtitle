#!/usr/bin/env python3
"""Observed official Silero revision JIT vs ONNX candidate, using exact stable-ts probability loop.
No ASR model, Android substitution or release claim. Exact mask equality is the gate.
"""
import ast
import hashlib
from pathlib import Path
import sys
import subprocess
from typing import List, Optional, Tuple
import warnings

import numpy as np
import onnxruntime
import torch
from tqdm import tqdm

work=Path(sys.argv[1])
assert torch.__version__=="2.11.0+cpu",torch.__version__
assert onnxruntime.__version__=="1.32.0"
PINS={
    "stable_silero_vad.py":"3b2f54377da3325bb2478b44ccfa4c593d931f9c571bae0970f487f3710057f7",
    "silero_utils.py":"bc924159a5db3797350848d3b4ecf0b85823a934420bcb55bdd2c1414daa22a7",
    "stable-silero.jit":"07b3e9d41c520f59db3ca3f38fb944eb87e641bc3108ba14254f062b3fd9b24a",
    "stable-silero.onnx":"f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31",
    "utils.py":"fb71cfcbff86546aeec7f4b3cc26ac5844bceea183a03e4a9b61bc18ea5f3253",
    "neutral-ja.f32":"826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd",
    "distinct-ja.f32":"8bbe00f0d69a3996e6e7034c5949baf76c446af4c084e5c8bbb855c7d902b329"
}
for name,digest in PINS.items():
    assert hashlib.sha256((work/name).read_bytes()).hexdigest()==digest,name
ns=dict(np=np,torch=torch,tqdm=tqdm,List=List,Optional=Optional,Tuple=Tuple,warnings=warnings)
def selected(file,names):
    tree=ast.parse((work/file).read_bytes())
    body=[x for x in tree.body if getattr(x,"name",None) in names]
    assert {x.name for x in body}==set(names)
    exec(compile(ast.Module(body=body,type_ignores=[]),file,"exec"),ns)
selected("utils.py",{"SetTorchThread","mask2timing"})
selected("stable_silero_vad.py",{"compute_vad_probs"})
selected("silero_utils.py",{"init_jit_model","OnnxWrapper"})
torch.set_num_threads(1)
jit=ns["init_jit_model"](str(work/"stable-silero.jit"))
onnx=ns["OnnxWrapper"](str(work/"stable-silero.onnx"),force_onnx_cpu=True)
print("Observed official Silero revision 446da2ad95fc90d67a3b12e12ea3f5410b9b3ec4; JIT and default-opset ONNX; CPU only.",flush=True)
neutral=np.fromfile(work/"neutral-ja.f32",dtype="<f4")
distinct=np.fromfile(work/"distinct-ja.f32",dtype="<f4")
rng=np.random.default_rng(2711)
cases=[
    ("neutral",neutral),("distinct_four",distinct),
    ("neutral_quiet_10pct",neutral*np.float32(.1)),("neutral_50pct",neutral*np.float32(.5)),
    ("neutral_5pct",neutral*np.float32(.05)),
    ("distinct_30pct",distinct*np.float32(.3))
]
for n in (1,511,512,513,1024,32769):
    cases.append((f"silence-{n}",np.zeros(n,np.float32)))
    cases.append((f"noise-{n}",rng.uniform(-.02,.02,n).astype(np.float32)))
    cases.append((f"neutral-tail-{n}",neutral[:n]))
# Real application-compatible native Java ORT on the same ARM64 host.
dest=work/"java-native-probs";dest.mkdir(exist_ok=True)
inputs=[]
for name,pcm in cases:
    p=dest/(name+".f32")
    np.asarray(pcm,dtype="<f4").tofile(p)
    inputs.append(str(p))
subprocess.run(["java","-cp",sys.argv[2],"com.studiosubtitle.StableSileroCli",str(work/"stable-silero.onnx"),
    str(dest),*inputs],check=True,timeout=180)
mismatches={.35:0,.25:0,.1:0};maxdiff=0.;java_max=0.;java_masks={.35:0,.25:0,.1:0};total=0
java_exact=True
for name,pcm in cases:
    assert len(pcm)>0 and np.isfinite(pcm).all() and np.max(np.abs(pcm))<=1
    data=torch.from_numpy(np.ascontiguousarray(pcm,dtype=np.float32).copy())
    jit.reset_states();onnx.reset_states()
    a=np.array(ns["compute_vad_probs"](jit,data,16000,512,progress=False),dtype=np.float64)
    b=np.array(ns["compute_vad_probs"](onnx,data,16000,512,progress=False),dtype=np.float64)
    assert len(a)==len(b)==(len(pcm)+511)//512 and np.isfinite(a).all() and np.isfinite(b).all()
    assert np.all((0<=a)&(a<=1)) and np.all((0<=b)&(b<=1))
    java=np.fromfile(dest/(name+".f32.probs"),dtype="<f4")
    assert len(java)==len(b) and np.isfinite(java).all()
    native_delta=float(np.max(np.abs(java-b)));java_max=max(java_max,native_delta)
    java_exact=java_exact and np.array_equal(java,b)
    delta=float(np.max(np.abs(a-b)));maxdiff=max(maxdiff,delta);total+=len(a)
    counts=[]
    for threshold in mismatches:
        x=a<threshold;y=b<threshold;bad=int(np.count_nonzero(x!=y))
        mismatches[threshold]+=bad;counts.append((threshold,bad))
        java_masks[threshold]+=int(np.count_nonzero(x!=(java.astype(np.float64)<threshold)))
        # Real stable-ts mask-to-timing function, clipping final partial row.
        kwargs=dict(time_offset=0.,second_per_unit=.032,min_start=0.,max_end=round(len(pcm)/16000,3))
        ta=ns["mask2timing"](x,**kwargs);tb=ns["mask2timing"](y,**kwargs)
        if bad==0:
            assert (ta is None)==(tb is None)
            if ta is not None:
                assert np.array_equal(ta[0],tb[0]) and np.array_equal(ta[1],tb[1])
    print(f"{name}: {len(a)} source windows, max probability delta={delta:.9g}, differing masks={counts}",flush=True)
print(f"STABLE_TS_OFFICIAL_DETECTOR_CANDIDATE: {len(cases)} inputs, {total} probability windows, max_abs_delta={maxdiff:.9g}, differing masks={mismatches}",flush=True)
print(f"NATIVE_JAVA_ORT_STABLE_TS: {len(cases)} inputs, {total} rows, ONNX-vs-Java max delta={java_max:.9g}, bit-exact={java_exact}, JIT-vs-Java masks={java_masks}",flush=True)
assert java_exact and not any(java_masks.values()),"Native Java ORT differs; preserve diagnostic, do not promote."
assert not any(mismatches.values()),"Official ONNX does not reproduce all observed JIT masks. Keep native substitution gated."
print("Candidate equality supported only for these masks, pinned model revision and host. Android ONNX runtime still unverified.",flush=True)
