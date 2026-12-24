#!/usr/bin/env python3
"""Deterministic differential cases using the actual pinned upstream pure timeline methods.
No Torch, VAD inference, ASR or protected media is loaded. Only type annotations are stubbed.
Source files must match their exact documented SHA-256 values.
Usage: python generate_stable_core_cases.py DIR OUTPUT.tsv
"""
import ast
import bisect
from collections import namedtuple
from itertools import chain
import gzip
import hashlib
from pathlib import Path
import random
import sys
from types import SimpleNamespace
from typing import Optional, Tuple, List, Union, Iterable
import warnings
import numpy as np

PINS={
    "result.py":"76e27569e3c2cdb6e93f54d7f08bd9db75ed7ce1cdedb0816519443a001cd5a6",
    "stabilization.py":"adc106d726b8d507756f9b15ed8845a98d310395e62badbef07d0ee43edcd34d",
    "utils.py":"fb71cfcbff86546aeec7f4b3cc26ac5844bceea183a03e4a9b61bc18ea5f3253",
    "default.py":"38b81a223b53957e2821a01f756b7b24f49f35d60c8e774bf43e3fda18c513d3",
    "transcribe.py":"5d5ffb00018561d3d529b2c72e1d9f5fff055bea725f3cccc7c6c67f5cc8ffe4",
    "vad.py":"cf788bf47ae41f117020338e4d2a2f041640ae8f6d75cf528c53a6536d55eaeb"
}
def load(directory):
    trees={}
    for name,digest in PINS.items():
        data=(directory/name).read_bytes()
        assert hashlib.sha256(data).hexdigest()==digest,name
        trees[name]=ast.parse(data)
    ns=dict(np=np,bisect=bisect,SimpleNamespace=SimpleNamespace,Optional=Optional,Tuple=Tuple,List=List,
        Union=Union,Iterable=Iterable,warnings=warnings,chain=chain,
        torch=SimpleNamespace(Tensor=type("UnusedTorchType",(),{})))
    def get(file,name):
        return next(x for x in trees[file].body if getattr(x,"name",None)==name)
    def ex(body):
        exec(compile(ast.Module(body=body,type_ignores=[]),"pinned source AST","exec"),ns)
    def cls(file,name,methods):
        c=get(file,name)
        c.body=[x for x in c.body if getattr(x,"name",None) in methods]
        return c
    ns["Segment"]=SimpleNamespace
    ex([get("vad.py","SpeechTimestampsMap"),get("transcribe.py","restore_speech_timestamps")])
    default=trees["default.py"].body
    defaults=next(x for x in default if isinstance(x,ast.Assign) and any(isinstance(t,ast.Name) and t.id=="DEFAULT_KWARGS" for t in x.targets))
    ex([defaults,*[get("default.py",n) for n in ("has_key","get_val","get_append_punctuations","get_min_word_dur")]])
    ex([get("utils.py","mask2timing"),get("stabilization.py","suppress_silence"),get("result.py","_round_timestamp")])
    ex([cls("result.py","WordTiming",{"__init__","round","start","end","suppress_silence"}),
        cls("result.py","Segment",{"__init__","round","start","end","has_words","ori_has_words","suppress_silence"}),
        cls("result.py","WhisperResult",{"has_words","all_words","all_words_or_segments","force_order","remove_no_word_segments"})])
    assert ns["get_min_word_dur"]()==.1
    return ns

def word(i,text,start,end):
    return SimpleNamespace(word=text,tokens=[i],start=start,end=end,probability=.9)
def seg(tokens,words,start,end):
    return SimpleNamespace(tokens=tokens,words=words,start=start,end=end)
def encode(segs,metadata=None):
    out=[]
    for s in segs:
        tokens=metadata[id(s)] if metadata is not None else s.tokens
        w=";".join(",".join([x.word,".".join(map(str,x.tokens)),repr(float(x.start)),repr(float(x.end)),repr(float(x.probability))]) for x in s.words)
        out.append(f"{repr(float(s.start))},{repr(float(s.end))},{'.'.join(map(str,tokens))}:{w}")
    return "/".join(out)
def spans_txt(spans):return ";".join(f"{a},{b}" for a,b in spans)
def intervals_txt(times):return ";".join(f"{repr(float(a))},{repr(float(b))}" for a,b in times)
def snapshot(parts):return [(float(w.start),float(w.end)) for s in parts for w in s.words]

def produce(ns,rng,index):
    samples=rng.randrange(8000,180001)
    n=rng.randrange(1,7)
    limits=sorted(rng.sample(range(1,samples),2*n))
    spans=list(zip(limits[::2],limits[1::2]))
    total=sum(b-a for a,b in spans)/16000
    # Mostly plausible but varied overlap, fractional boundary and wordless cases.
    parts=[];token=10;t=0.
    for seg_index in range(rng.randrange(1,5)):
        count=rng.randrange(1,6) if (index+seg_index)%7 else 0
        words=[]
        for _ in range(count):
            start=max(0.0,t+rng.uniform(-.12,.18))
            end=start+rng.uniform(.03,.45)
            # Occasionally test previously observed reversals without clamping them.
            if index%19==0 and token%3==0:end=max(0.0,start-.02)
            if index%8!=0:
                start=min(start,total);end=min(end,total)
            words.append(word(token,rng.choice(["語","。","A」","は","hello","！"]),start,end))
            token+=1;t=end
        if words:
            parts.append(seg([x.tokens[0] for x in words],words,words[0].start,words[-1].end))
        else:
            start=min(total,max(0,t));end=min(total,start+.08)
            parts.append(seg([token],[],start,end));token+=1;t=end
    inp=encode(parts)
    expected_ids=[x for part in parts for x in part.tokens]
    probs=[]
    while len(probs)<(samples+511)//512:
        probs.extend([rng.choice([0.,.1,.249,.25,.251,.4,.9])]*rng.randrange(1,10))
    probs=probs[:(samples+511)//512]
    probs=[float(np.float32(p)) for p in probs]
    mask=np.asarray(probs)<.25
    times=ns["mask2timing"](mask,second_per_unit=.032,min_start=0.,max_end=round(samples/16000,3))
    intervals=[] if times is None else list(zip(*times))
    restored=list(ns["restore_speech_timestamps"](parts,[{"start":a,"end":b} for a,b in spans],16000))
    restore_text=encode(restored)
    stable=[];meta={}
    for p in restored:
        w=[dict(word=x.word,tokens=x.tokens,start=x.start,end=x.end,probability=x.probability) for x in p.words]
        s=ns["Segment"](start=p.start,end=p.end,words=w,tokens=p.tokens,ignore_unused_args=True)
        stable.append(s);meta[id(s)]=p.tokens
    result=ns["WhisperResult"]()
    result.segments=stable
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")
        result.force_order()
    ts=[v for p in result.all_words_or_segments() for v in (p.start,p.end)]
    sortable=all(a<=b for a,b in zip(ts,ts[1:]))
    common=[f"case-{index:03d}",str(samples),spans_txt(spans),",".join(map(repr,probs)),inp,
            intervals_txt(intervals),restore_text]
    if not sortable:return common+["ERROR","","","",""]
    removed=[s for s in stable if not s.has_words]
    result.remove_no_word_segments(any(x.has_words for x in stable),reassign_ids=False)
    ordered=encode(result.segments,meta);omitted=encode(removed,meta)
    starts=np.array([a for a,b in intervals]);ends=np.array([b for a,b in intervals])
    for s in result.segments:
        s.suppress_silence(starts,ends,min_word_dur=.1,word_level=True,nonspeech_error=.1,use_word_position=True)
    adjusted=encode(result.segments,meta)
    actual_ids=[x for part in result.segments for w in part.words for x in w.tokens]
    def bounds(s):
        return 0<=s.start<=s.end<=samples/16000 and all(0<=w.start<=w.end<=samples/16000 for w in s.words)
    final_words=[w for p in result.segments for w in p.words]
    safe=all(bounds(s) for s in restored+result.segments) and all(a.end<=b.start for a,b in zip(final_words,final_words[1:]))
    return common+["OK",ordered,adjusted,omitted,("1" if expected_ids==actual_ids else "0")+("1" if safe else "0")]

def main():
    ns=load(Path(sys.argv[1]))
    rng=random.Random(6263)
    cases=[produce(ns,rng,i) for i in range(128)]
    data=("# case/sample count/ranges/probabilities/input/silence/restored/status/ordered/adjusted/omitted/flags\n"+"\n".join("\t".join(x) for x in cases)+"\n").encode("utf-8")
    destination=Path(sys.argv[2])
    destination.write_bytes(gzip.compress(data,mtime=0) if destination.suffix==".gz" else data)
    print("Pinned reference cases:",len(cases),"force-order errors:",sum(c[7]=="ERROR" for c in cases))
if __name__=="__main__":
    main()
