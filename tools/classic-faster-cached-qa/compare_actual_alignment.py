#!/usr/bin/env python3
"""Compare actual host native batch output to pinned Faster-Whisper batched generation.
Uses the *same* verified model and the previously checked neutral two-window input.
No download or fallback; no word timing, subtitle, or stable-ts regrouping claim.
"""
import ast
import base64
import itertools
from math import ceil
from dataclasses import dataclass
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import subprocess
import sys
from types import SimpleNamespace
from typing import List, Dict, Optional, Tuple, Union, Iterable
import zlib

import ctranslate2
import numpy as np
import tokenizers

native, model, fixture, up, probe, kotlin_jar, kotlin_stdlib = map(Path,sys.argv[1:8])
distinct=len(sys.argv)==9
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
# Replay previously independently verified repeated input, or run pinned actual VAD/packing
# for four different complete CC BY 4.0 Japanese utterances.
pcm=np.fromfile(fixture,dtype="<f4")
if distinct:
    assert hashlib.sha256(fixture.read_bytes()).hexdigest()=="8bbe00f0d69a3996e6e7034c5949baf76c446af4c084e5c8bbb855c7d902b329"
    vad_py=up/"vad.py";vad_model=Path(sys.argv[8])
    assert hashlib.sha256(vad_py.read_bytes()).hexdigest()=="cf788bf47ae41f117020338e4d2a2f041640ae8f6d75cf528c53a6536d55eaeb"
    assert hashlib.sha256(vad_model.read_bytes()).hexdigest()=="914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9"
    tree=ast.parse(vad_py.read_bytes())
    keep={"VadOptions","get_speech_timestamps","collect_chunks","SileroVADModel"}
    tree.body=[v for v in tree.body if getattr(v,"name","") in keep]
    assert {v.name for v in tree.body}==keep
    ns_vad=dict(np=np,dataclass=dataclass,Dict=Dict,List=List,Optional=Optional,Tuple=Tuple)
    exec(compile(tree,"pinned-vad.py","exec"),ns_vad)
    detector=ns_vad["SileroVADModel"](str(vad_model))
    ns_vad["get_vad_model"]=lambda:detector
    spans=ns_vad["get_speech_timestamps"](pcm,ns_vad["VadOptions"](max_speech_duration_s=30,min_silence_duration_ms=160))
    chunks,meta=ns_vad["collect_chunks"](pcm,spans,max_duration=30)
    packed=[x for x in chunks if len(x)]
    assert 1<=len(packed)<=8 and all(len(x)<=480000 for x in packed)
    assert sum(len(x) for x in packed)==sum(s["end"]-s["start"] for s in spans)
    print("Distinct input prepared by pinned VAD:",{ "source_samples":len(pcm),"retained_samples":sum(len(x) for x in packed),"windows":[len(x) for x in packed],"checksums":[f"{zlib.crc32(x.astype('<f4').tobytes()):08x}" for x in packed]},flush=True)
else:
    assert hashlib.sha256(fixture.read_bytes()).hexdigest()=="826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd"
    original=np.concatenate([part for i in range(6) for part in (pcm,np.zeros(5000+i*1900 if i<5 else 0,dtype=np.float32))])
    spans=[(22784,88832),(88832,106240),(106240,150784),(172288,237568),(237568,254976),(254976,299776),
           (322816,389376),(389376,406016),(406016,450304),(475904,541184),(541184,558848),(558848,603392),
           (630528,696832),(696832,713472),(713472,758016),(787200,852480),(852480,870144),(870144,908000)]
    packed=[np.concatenate([original[a:b] for a,b in group]) for group in (spans[:11],spans[11:])]
    assert [len(x) for x in packed]==[465920,292832]
    assert [f"{zlib.crc32(x.astype('<f4').tobytes()):08x}" for x in packed]==["83c99f96","79de648b"]
paths=[Path(f"speech-window-{i}.f32").resolve() for i in range(len(packed))]
for x,path in zip(packed,paths):x.astype("<f4").tofile(path)
# Real native batch generation and DTW, followed by Kotlin grouping/timing.
packet_path=Path("native-faster-fst1.bin").resolve()
env=os.environ.copy();env["STUDIO_FASTER_PACKET"]=str(packet_path)
result=subprocess.run([str(native.resolve()),str(model.resolve()),*map(str,paths)],check=True,text=True,capture_output=True,timeout=600,env=env)
assert packet_path.is_file() and 16<=packet_path.stat().st_size<=262144
native_rows=[json.loads(l) for l in result.stdout.splitlines() if l.startswith("{")]
assert len(native_rows)==len(packed)
tree=ast.parse(tr.read_bytes())
def top(name):
    return next(x for x in tree.body if getattr(x,"name",None)==name)
def member(cls,name):
    return next(x for x in top(cls).body if getattr(x,"name",None)==name)
body=[top("get_suppressed_tokens"),top("merge_punctuations"),top("get_compression_ratio"),
      member("WhisperModel","get_prompt"),member("WhisperModel","_split_segments_by_timestamps"),
      member("WhisperModel","find_alignment"),member("WhisperModel","add_word_timestamps"),
      member("BatchedInferencePipeline","generate_segment_batched"),member("BatchedInferencePipeline","forward")]
ns=dict(np=np,zlib=zlib,itertools=itertools,ceil=ceil,Tokenizer=tk.Tokenizer,Tuple=Tuple,List=List,Optional=Optional,Dict=Dict,
        Union=Union,Iterable=Iterable,TranscriptionOptions=object,ctranslate2=ctranslate2)
exec(compile(ast.Module(body=body,type_ignores=[]),str(tr),"exec"),ns)
tokenizer=tk.Tokenizer(tokenizers.Tokenizer.from_file(str(model/"tokenizer.json")),True,task="transcribe",language="ja")
engine=ctranslate2.models.Whisper(str(model.resolve()),device="cpu",compute_type="int8_float32",intra_threads=4,inter_threads=1)
assert engine.compute_type=="int8_float32"
capture={}
class Capture:
    def generate(self,*args,**kwargs):
        results=engine.generate(*args,**kwargs)
        capture["scores"]=[r.scores[0] for r in results]
        return results
    def align(self,*args,**kwargs):
        results=engine.align(*args,**kwargs)
        capture["path"]=[[list(x) for x in r.alignments] for r in results]
        capture["probs"]=[r.text_token_probs for r in results]
        return results
class Model:
    max_length=448
    frames_per_second=100
    time_precision=.02
    input_stride=2
    tokens_per_second=50
    def __init__(self):
        self.model=Capture()
    get_prompt=ns["get_prompt"]
    _split_segments_by_timestamps=ns["_split_segments_by_timestamps"]
    find_alignment=ns["find_alignment"]
    add_word_timestamps=ns["add_word_timestamps"]
    def encode(self,features):
        assert features.shape==(len(packed),80,3000)
        return engine.encode(ctranslate2.StorageView.from_array(features),to_cpu=False)
class Batched:
    def __init__(self):
        self.model=Model()
        self.last_speech_timestamp=0.
    def generate_segment_batched(self,*args,**kwargs):
        encoded,rows=ns["generate_segment_batched"](self,*args,**kwargs)
        capture["raw_rows"]=rows
        return encoded,rows
    forward=ns["forward"]
options=SimpleNamespace(initial_prompt=None,hotwords=None,without_timestamps=False,max_new_tokens=None,
    multilingual=False,beam_size=2,patience=2.,length_penalty=1.,suppress_blank=True,
    suppress_tokens=ns["get_suppressed_tokens"](tokenizer,[-1]),temperatures=[0.],
    repetition_penalty=1.,no_repeat_ngram_size=0,word_timestamps=True,
    prepend_punctuations="\"'“¿([{-",append_punctuations="\"'.。,，!！?？:：”)]}、")
extract=ft.FeatureExtractor(feature_size=80)
features=[];metadata=[];off=0
for x in packed:
    f=extract(x)[...,:-1]
    features.append(np.pad(f,((0,0),(0,3000-f.shape[-1]))))
    metadata.append(dict(offset=off/16000.,duration=len(x)/16000.))
    off+=len(x)
features=np.stack(features).astype("float32")
batched=Batched()
# The pinned upstream emits no per-word tokens in forward()['words']. Observe the
# actual merge_punctuations results before that metadata is discarded. This wrapper
# delegates to the exact function and does not mutate or synthesize its word IDs.
original_merge=ns["merge_punctuations"]
capture["merged_words"]=[]
def observed_merge(alignment,prepend,append):
    original_merge(alignment,prepend,append)
    capture["merged_words"].append([(w["word"],list(w["tokens"])) for w in alignment if w["word"]])
ns["merge_punctuations"]=observed_merge
reference=batched.forward(features,tokenizer,metadata,options)
assert len(reference)==len(native_rows)==len(capture["raw_rows"])==len(capture["path"])
def join(xs):return ",".join(map(str,xs))
lines=[];total_ids=0;total_pairs=0;total_words=0
for i,(n,raw,forward,m) in enumerate(zip(native_rows,capture["raw_rows"],reference,metadata)):
    assert n["tokens"]==raw["tokens"] and not n["capped"]
    np.testing.assert_allclose([n["score"],n["avg_logprob"],n["no_speech_prob"]],
                               [capture["scores"][i],raw["avg_logprob"],raw["no_speech_prob"]],atol=1e-4,rtol=0)
    frames=ceil(m["duration"])*100
    assert n["frames"]==frames and n["seek"]==int(m["offset"]*100)
    plan,_,_=batched.model._split_segments_by_timestamps(tokenizer,raw["tokens"],m["offset"],frames,m["duration"],0)
    assert len(plan)==len(n["segments"])==len(forward)
    for a,b in zip(n["segments"],plan):
        assert a["tokens"]==b["tokens"]
        np.testing.assert_allclose([a["start"],a["end"]],[b["start"],b["end"]],atol=1e-12,rtol=0)
    assert n["text"]==[x for s in plan for x in s["tokens"] if x<tokenizer.eot]
    remaining=raw["tokens"][sum(len(s["tokens"]) for s in plan):]
    assert n["deferred_text"]==[x for x in remaining if x<tokenizer.eot]
    assert n["path"]==capture["path"][i]
    np.testing.assert_allclose(n["probabilities"],capture["probs"][i],atol=1e-7,rtol=0)
    dest=Path(f"native-aligned-mel-{i}.bin")
    subprocess.run([str(probe.resolve()),"dump",str(paths[i]),str(dest)],check=True)
    actual_mel=np.fromfile(dest,dtype="<f4").reshape(80,3000)
    assert np.array_equal(actual_mel,features[i]),"corrected feature arithmetic regression"
    lines.extend([f"W\t{n['seek']}\t{n['frames']}",f"T\t{join(n['text'])}",f"P\t{join(n['probabilities'])}",
                  "A\t"+";".join(join(x) for x in n["path"])])
    for s in n["segments"]:lines.append(f"S\t{s['start']}\t{s['end']}\t{join(s['tokens'])}")
    lines.append("E")
    total_ids+=len(n["tokens"]);total_pairs+=len(n["path"])
    print(f"window {i}: {len(n['tokens'])} generated IDs, {len(n['text'])} committed text IDs, "
          f"{len(n['deferred_text'])} deferred text IDs, {len(n['path'])} exact DTW pairs, rounded_frames={frames}",flush=True)
capture_file=Path("native-faster-alignment.tsv").resolve();capture_file.write_text("\n".join(lines)+"\n")
p=subprocess.run(["java","-cp",str(kotlin_jar.resolve())+":"+str(kotlin_stdlib.resolve()),
    "com.studiosubtitle.FasterWordTimingCli",str(model.resolve()),str(capture_file)],
    check=True,text=True,capture_output=True,timeout=180)
# Parse Kotlin output and compare all words/times/probabilities and segment bounds
# to actual upstream BatchedInferencePipeline.forward, not a second Kotlin replay.
records=[];at=None;seg=None
for line in p.stdout.splitlines():
    x=line.split("\t")
    if x[0]=="W":
        at=dict(index=int(x[1]),last=float(x[2]),segments=[]);records.append(at)
    elif x[0]=="S":
        seg=dict(start=float(x[2]),end=float(x[3]),words=[]);at["segments"].append(seg)
    elif x[0]=="D":
        seg["words"].append(dict(word=base64.b64decode(x[1]).decode("utf-8"),start=float(x[2]),
                                end=float(x[3]),probability=float(x[4]),
                                ids=[int(z) for z in x[5].split(",") if z]))
    else:assert x[0]=="E"
assert len(records)==len(reference)==len(capture["merged_words"])
# Annotate the oracle's live output with independently observed original alignment
# token groups after both punctuation merges; actual forward times/text are untouched.
for refwin,groups in zip(reference,capture["merged_words"]):
    words=[w for s in refwin for w in s["words"]]
    assert len(words)==len(groups)
    for word,(txt,ids) in zip(words,groups):
        assert word["word"]==txt and ids
        word["tokens"]=ids
for i,(got,want,native) in enumerate(zip(records,reference,native_rows)):
    assert got["index"]==i and len(got["segments"])==len(want)
    assert [tok for s in got["segments"] for w in s["words"] for tok in w["ids"]]==native["text"]
    for g,s in zip(got["segments"],want):
        np.testing.assert_allclose([g["start"],g["end"]],[s["start"],s["end"]],atol=1e-12,rtol=0)
        assert len(g["words"])==len(s["words"])
        for a,b in zip(g["words"],s["words"]):
            assert a["word"]==b["word"] and a["ids"]==b["tokens"]
            np.testing.assert_allclose([a["start"],a["end"]],[b["start"],b["end"]],atol=1e-12,rtol=0)
            np.testing.assert_allclose(a["probability"],b["probability"],atol=1e-7,rtol=0)
        total_words+=len(g["words"])
np.testing.assert_allclose(records[-1]["last"],batched.last_speech_timestamp,atol=1e-12,rtol=0)
print(f"FASTER_ACTUAL_BATCHED_WORD_TIMING_{'DISTINCT' if distinct else 'REPEATED'}: "
      f"{len(packed)} windows, {total_ids} exact generated IDs, {total_pairs} exact DTW pairs, "
      f"{total_words} exact words/compacted timings. Stable-ts and source restore not run.",flush=True)

# Parse the actual C++ FST1 wire used by the Android JNI bridge, using the
# independent validated Kotlin packet parser, source geometry and pinned vocabulary.
# The prior native JSON path above remains an independent strict acoustic oracle.
q=subprocess.run(["java","-cp",str(kotlin_jar.resolve())+":"+str(kotlin_stdlib.resolve()),
    "com.studiosubtitle.FasterPacketActualCli",str(model.resolve()),str(packet_path),*map(str,paths)],
    check=True,text=True,capture_output=True,timeout=180)
parsed=[];timed=[];row=None;seg=None;complete=None
def ints(t):return [int(x) for x in t.split(",") if x]
for line in q.stdout.splitlines():
    a=line.split("\t");key=a[0]
    if key=="R":
        row=dict(offset=int(a[1]),samples=int(a[2]),score=float(a[3]),avg_logprob=float(a[4]),no_speech_prob=float(a[5]),seek=int(a[6]),frames=int(a[7]),segments=[]);parsed.append(row)
    elif key=="I":row["tokens"]=ints(a[1])
    elif key=="C":row["text"]=ints(a[1])
    elif key=="U":row["deferred_text"]=ints(a[1])
    elif key=="S":row["segments"].append(dict(start=float(a[1]),end=float(a[2]),tokens=ints(a[3])))
    elif key=="P":row["probabilities"]=[float(v) for v in a[1].split(",") if v]
    elif key=="A":row["path"]=[ints(v) for v in a[1].split(";") if v]
    elif key=="Y":
        seg=dict(start=float(a[1]),end=float(a[2]),words=[]);timed.append(seg)
    elif key=="D":
        seg["words"].append(dict(word=base64.b64decode(a[1]).decode(),start=float(a[2]),end=float(a[3]),probability=float(a[4]),ids=ints(a[5])))
    elif key=="F":complete=a[1]=="true"
    else:assert key in ("E","Z"),key
assert len(parsed)==len(native_rows)
for a,b in zip(parsed,native_rows):
    for key in ("offset","samples","seek","frames","tokens","text","deferred_text","segments","path"):
        assert a[key]==b[key],key
    for key in ("score","avg_logprob","no_speech_prob","probabilities"):
        assert np.array_equal(np.asarray(a[key],np.float32),np.asarray(b[key],np.float32)),key
assert timed==[s for win in records for s in win["segments"]]
assert complete==(not any(n["deferred_text"] for n in native_rows))
assert complete
print(f"FASTER_ACTUAL_NATIVE_PACKET_FST1: {packet_path.stat().st_size} bytes, {len(parsed)} windows, all raw IDs/metadata/DTW and Kotlin word slots exact.",flush=True)

# Export only after all previous actual-model, raw ID, DTW and Kotlin word assertions pass.
# The composed timing oracle consumes the original source, not packed/stitched PCM.
assert not any(n["deferred_text"] for n in native_rows),"Uncommitted text must not reach stable-ts regroup."
src=pcm if distinct else original
src.astype("<f4").tofile("prepared-speech-source.f32")
span_pairs=[(s["start"],s["end"]) for s in spans] if distinct else spans
Path("prepared-spans.tsv").write_text("\n".join(f"{a}\t{b}" for a,b in span_pairs)+"\n")
def scalar(x):
    if isinstance(x,np.generic):return x.item()
    raise TypeError(type(x))
Path("prepared-words.json").write_text(json.dumps(
    {"native":records,"reference":reference,"raw":[n["segments"] for n in native_rows]},
    ensure_ascii=False,allow_nan=False,default=scalar))
