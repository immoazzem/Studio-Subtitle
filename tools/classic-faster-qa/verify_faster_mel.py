#!/usr/bin/env python3
"""Run actual native MEL vs pinned Faster-Whisper BatchedInferencePipeline feature input.
Usage: python verify_faster_mel.py pinned-feature-extractor.py native-mel-cli [normalized-fleurs.f32]
No model weights, no speech synthesis, no ASR.
"""
from pathlib import Path
import hashlib
import importlib.util
import subprocess
import sys
import tempfile
import numpy as np

path=Path(sys.argv[1])
assert hashlib.sha256(path.read_bytes()).hexdigest()=="e403966dbc592a53695eea2aea24fa60bab50ef6755e0076b311f907be7a397c"
spec=importlib.util.spec_from_file_location("pinned_features",path)
m=importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)
extract=m.FeatureExtractor(feature_size=80)
cli=str(Path(sys.argv[2]).resolve())
rng=np.random.default_rng(17)
cases=[(f"edge-{n}",rng.uniform(-.5,.5,n).astype("<f4")) for n in (1,159,160,161,319,320,321,15871,479999,480000)]
if len(sys.argv)>3:
    original=np.fromfile(sys.argv[3],dtype="<f4")
    assert hashlib.sha256(Path(sys.argv[3]).read_bytes()).hexdigest()=="826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd"
    packed=np.concatenate([original[a:b] for a,b in ((22784,88832),(88832,106240),(106240,144000))])
    assert len(packed)==121216
    cases.extend([("actual-retained-ja",packed),("actual-fractional-edge",packed[:-17])])
with tempfile.TemporaryDirectory() as folder:
    source=Path(folder)/"pcm.f32";dest=Path(folder)/"mel.bin"
    total=0;max_error=0
    for name,pcm in cases:
        pcm.astype("<f4",copy=False).tofile(source)
        subprocess.run([cli,str(source),str(dest)],check=True)
        actual=np.fromfile(dest,dtype="<f4").reshape(80,3000)
        # transcribe.py's actual inner batched input; padding is literal feature zeros.
        feat=extract(pcm)[...,:-1]
        expected=np.pad(feat,((0,0),(0,3000-feat.shape[-1])))
        error=float(np.max(np.abs(actual-expected)))
        assert np.isfinite(actual).all() and np.max(np.abs(actual[:,len(pcm)//160:]),initial=0)==0
        np.testing.assert_allclose(actual,expected,atol=3e-6,rtol=0)
        max_error=max(max_error,error);total+=actual.size
        print(f"{name}: {len(pcm)} samples, {feat.shape[-1]} frames, max_abs_error={error:.9g}")
    print(f"{len(cases)} cases, {total} values, max_abs_error={max_error:.9g}")
