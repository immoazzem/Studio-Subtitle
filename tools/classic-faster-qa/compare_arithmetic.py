#!/usr/bin/env python3
"""One bounded arithmetic attempt: exact NumPy-pinned pocketfft and independently isolated matrix/normalization.
No CT2/model load, no changing decoder parameters.
"""
import ctypes as c
import hashlib
import importlib.util
from pathlib import Path
import sys
import numpy as np

libpath, feature_py, pcm_path=map(Path,sys.argv[1:])
assert hashlib.sha256(feature_py.read_bytes()).hexdigest()=="e403966dbc592a53695eea2aea24fa60bab50ef6755e0076b311f907be7a397c"
assert hashlib.sha256(pcm_path.read_bytes()).hexdigest()=="826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd"
np.show_config()
spec=importlib.util.spec_from_file_location("feature_reference",feature_py)
m=importlib.util.module_from_spec(spec);spec.loader.exec_module(m)
extract=m.FeatureExtractor()
lib=c.CDLL(str(libpath.resolve()))
f32=np.ctypeslib.ndpointer(dtype=np.float32,flags="C_CONTIGUOUS")
for name,args in (
    ("studio_tables",[f32,f32]),("studio_old_fft",[f32,f32,c.c_size_t]),
    ("studio_pocketfft",[f32,f32,c.c_size_t]),("studio_pocketfft_double",[f32,f32,c.c_size_t]),("studio_power",[f32,f32,c.c_size_t]),
    ("studio_power_numpy",[f32,f32,c.c_size_t]),("studio_matrix",[f32,f32,f32,c.c_size_t,c.c_bool]),("studio_norm",[f32,f32,c.c_size_t])):
    f=getattr(lib,name);f.argtypes=args;f.restype=None
def diff(name,reference,actual):
    assert reference.shape==actual.shape
    count=int(np.count_nonzero(reference!=actual))
    maxerr=float(np.max(np.abs(reference-actual),initial=0))
    print(f"{name}: mismatched={count}/{reference.size}, max_abs={maxerr:.9g}",flush=True)
    return count
rwindow=np.hanning(401)[:-1].astype(np.float32)
rw=extract.mel_filters.copy()
nwindow=np.empty(400,np.float32);nw=np.empty((80,201),np.float32)
lib.studio_tables(nwindow,nw)
diff("Hann coefficients",rwindow,nwindow)
diff("Mel filter coefficients",rw,nw)
pcm=np.fromfile(pcm_path,dtype="<f4")
original=np.concatenate([part for i in range(6) for part in (pcm,np.zeros(5000+i*1900 if i<5 else 0,dtype=np.float32))])
spans=[(22784,88832),(88832,106240),(106240,150784),(172288,237568),(237568,254976),(254976,299776),
       (322816,389376),(389376,406016),(406016,450304),(475904,541184),(541184,558848),(558848,603392),
       (630528,696832),(696832,713472),(713472,758016),(787200,852480),(852480,870144),(870144,908000)]
packed=[np.concatenate([original[a:b] for a,b in group]) for group in (spans[:11],spans[11:])]
assert [len(x) for x in packed]==[465920,292832]
def split_frames(x):
    padded=np.pad(np.pad(x,(0,160)),(200,200),mode="reflect")
    # The first padding is constant zero, the second is reflection, matching pinned STFT.
    return np.lib.stride_tricks.sliding_window_view(padded,400)[::160][:-1].copy()
def fft(f,input):
    out=np.empty((input.shape[0],201,2),np.float32);f(input,out,len(input))
    return out.view(np.complex64).reshape(input.shape[0],201)
def power(fft_values, power_fn=lib.studio_power):
    src=np.ascontiguousarray(fft_values).view(np.float32)
    p=np.empty(fft_values.shape,np.float32);power_fn(src,p,len(p));return p
def matrix(w,p,fma=False):
    out=np.empty((80,p.shape[0]),np.float32)
    lib.studio_matrix(w,np.ascontiguousarray(p),out,len(p),fma);return out
def norm(x):
    out=np.empty(x.shape,np.float32);x=np.ascontiguousarray(x)
    lib.studio_norm(x,out,x.size);return out
def ref_norm(x):
    y=np.log10(np.clip(x,a_min=1e-10,a_max=None));y=np.maximum(y,y.max()-8.0)
    return (y+4.0)/4.0
total=0
rng=np.random.default_rng(3851)
cases=packed+[rng.uniform(-.5,.5,n).astype(np.float32) for n in (1,159,160,161,319,320,321,997,4781,16000,479999,480000)]
for idx,chunk in enumerate(cases):
    print(f"--- real packed window {idx}, {len(chunk)} samples ---",flush=True)
    frames=split_frames(chunk)
    rinput=np.ascontiguousarray(frames*rwindow)
    ninput=np.ascontiguousarray(frames*nwindow)
    ref_fft=np.fft.rfft(rinput,axis=-1).astype(np.complex64)
    exact_power=np.abs(ref_fft)**2
    # Isolate each candidate stage using identical upstream bytes.
    diff("old FFT, frozen upstream input",ref_fft,fft(lib.studio_old_fft,rinput))
    diff("NumPy float64-dispatch control",ref_fft,np.fft.rfft(rinput.astype(np.float64),axis=-1).astype(np.complex64))
    candidate=fft(lib.studio_pocketfft,rinput)
    diff("pinned pocketfft float, frozen upstream input",ref_fft,candidate)
    diff("pinned pocketfft double, frozen upstream input",ref_fft,fft(lib.studio_pocketfft_double,rinput))
    diff("native hypot/power, frozen upstream spectrum",exact_power,power(ref_fft))
    diff("NumPy finite SIMD hypot with FMA, frozen upstream spectrum",exact_power,power(ref_fft,lib.studio_power_numpy))
    # Use the actual reference's matrix layouts (power transpose is contiguous in F-order).
    oracle_matrix=rw @ exact_power.T
    diff("native scalar matrix, frozen upstream weights/power",oracle_matrix,matrix(rw.copy(),exact_power))
    diff("scalar fused matrix, frozen upstream weights/power",oracle_matrix,matrix(rw.copy(),exact_power,True))
    diff("native log+clip+norm, frozen upstream matrix",ref_norm(oracle_matrix),norm(oracle_matrix))
    # Practical replacement candidate: exact upstream FFT with current native Hann, Mel and normalization.
    expected=extract(chunk)[...,:-1]
    old=norm(matrix(nw,power(fft(lib.studio_old_fft,ninput))))[...,:-1]
    pocket=norm(matrix(nw,power(fft(lib.studio_pocketfft,ninput))))[...,:-1]
    diff("existing native arithmetic",expected,old)
    diff("pocketfft float replacement candidate",expected,pocket)
    pocket_double=norm(matrix(nw,power(fft(lib.studio_pocketfft_double,ninput))))[...,:-1]
    diff("pocketfft double replacement candidate",expected,pocket_double)
    # Same pinned double FFT kernel, NumPy finite SIMD magnitude, FMA matrix then source normalization.
    full=norm(matrix(nw,power(fft(lib.studio_pocketfft_double,ninput),lib.studio_power_numpy),True))[...,:-1]
    count=diff("source-grounded ARM candidate",expected,full)
    total+=count
print(f"EXACT_FEATURE_CANDIDATE={'MATCH' if total==0 else 'MISMATCH'}; mismatched_values={total}",flush=True)
# This is a diagnostic job: nonzero exit preserves the arithmetic parity gate.
assert total==0,"Source-grounded FFT/power/matrix candidate still leaves feature arithmetic mismatch; no app change."
