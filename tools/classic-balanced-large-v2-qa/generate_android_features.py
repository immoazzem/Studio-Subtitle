"""Export only the pinned neutral 9s fixture's exact host log-mel input."""
import argparse
import hashlib
import json
import runpy
from pathlib import Path

import numpy as np
from run_large_v2 import inputs, pinned_ast, PCM_SHA256
from large_v2_contract import verify_files, SIDECARS

def main():
    p=argparse.ArgumentParser(description=__doc__)
    for arg in ("model","upstream","fixture","output"):
        p.add_argument(arg,type=Path)
    p.add_argument("--sidecars-only",action="store_true",
        help="Precompute neutral features without weights; verify full model separately before inference")
    a=p.parse_args()
    if a.sidecars_only:
        verify_files(a.model,SIDECARS)
        print("WEIGHTS_NOT_VERIFIED: verify the full pinned model before any inference",flush=True)
    else:
        verify_files(a.model)
    tok,suppression,prompt=inputs(a.model,a.upstream)
    if prompt != [50258,50266,50359] or tok.eot!=50257 or tok.timestamp_begin!=50364:
        raise ValueError("unexpected tokenizer contract")
    if set(suppression)!=set(json.loads((a.model/"config.json").read_text())["suppress_ids"]):
        raise ValueError("default suppression disagrees with pinned host")
    raw=a.fixture.read_bytes()
    if hashlib.sha256(raw).hexdigest()!=PCM_SHA256:
        raise ValueError("incorrect fixture digest")
    x=np.frombuffer(raw,dtype="<f4")
    if x.size!=144000 or not np.isfinite(x).all():
        raise ValueError("unexpected fixture samples")
    pinned_ast(a.upstream,"feature_extractor.py")
    fe=runpy.run_path(str(a.upstream/"feature_extractor.py"))["FeatureExtractor"]()
    y=np.ascontiguousarray(fe(np.pad(x,(0,480000-len(x))))[:,:3000][None,:,:],dtype="<f4")
    if y.shape!=(1,80,3000) or not np.isfinite(y).all():
        raise ValueError("unexpected mel feature shape or values")
    blob=y.tobytes()
    if len(blob)!=960000:
        raise ValueError("unexpected feature length")
    with a.output.open("xb") as f:
        f.write(blob)
    print("FEATURE_SHA256",hashlib.sha256(blob).hexdigest())

if __name__=="__main__":
    main()
