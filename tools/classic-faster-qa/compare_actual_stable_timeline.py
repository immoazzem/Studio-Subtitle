#!/usr/bin/env python3
"""Compare actual native Java second detector + restored word timings + default regroup
against exact pinned Faster-Whisper restore and stable-ts Torch JIT + regroup methods.
Consumes the immediately preceding actual CT2/DTW oracle output; never invents text.
"""
import ast,base64,hashlib,json,subprocess,sys
from pathlib import Path
from types import SimpleNamespace
from typing import List,Optional,Tuple
import warnings

import numpy as np
import torch
from tqdm import tqdm
from generate_default_regroup_cases import regroup_namespace,source_words

work,source,java_cp=Path(sys.argv[1]),Path(sys.argv[2]),sys.argv[3]
assert torch.__version__=="2.11.0+cpu"
ns=regroup_namespace(source)
pins={"stable_silero_vad.py":"3b2f54377da3325bb2478b44ccfa4c593d931f9c571bae0970f487f3710057f7",
      "silero_utils.py":"bc924159a5db3797350848d3b4ecf0b85823a934420bcb55bdd2c1414daa22a7",
      "stable-silero.jit":"07b3e9d41c520f59db3ca3f38fb944eb87e641bc3108ba14254f062b3fd9b24a",
      "stable-silero.onnx":"f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31"}
for name,digest in pins.items():assert hashlib.sha256((source/name).read_bytes()).hexdigest()==digest,name
detector_ns=dict(np=np,torch=torch,tqdm=tqdm,List=List,Optional=Optional,Tuple=Tuple,warnings=warnings)
for name,objects in (("utils.py",{"SetTorchThread"}),("stable_silero_vad.py",{"compute_vad_probs"}),("silero_utils.py",{"init_jit_model"})):
    body=[x for x in ast.parse((source/name).read_bytes()).body if getattr(x,"name",None) in objects]
    assert {x.name for x in body}==objects
    exec(compile(ast.Module(body=body,type_ignores=[]),name,"exec"),detector_ns)
torch.set_num_threads(1)
jit=detector_ns["init_jit_model"](str(source/"stable-silero.jit"));jit.reset_states()
pcm_path=work/"prepared-speech-source.f32"
pcm=np.fromfile(pcm_path,dtype="<f4")
source_samples=len(pcm)
prob=np.asarray(detector_ns["compute_vad_probs"](jit,torch.from_numpy(pcm.copy()),16000,512,progress=False),dtype=np.float64)
assert len(prob)==(source_samples+511)//512
intervals=ns["mask2timing"](prob<.25,second_per_unit=.032,min_start=0.,max_end=round(source_samples/16000,3))
intervals=[] if intervals is None else list(zip(*intervals))

data=json.loads((work/"prepared-words.json").read_text())
span_rows=[dict(start=int(a),end=int(b)) for a,b in (l.split("\t") for l in (work/"prepared-spans.tsv").read_text().splitlines())]
raw=[];lines=[];expected_tokens=[]
for got,want,native in zip(data["native"],data["reference"],data["raw"],strict=True):
    assert len(got["segments"])==len(want)==len(native)
    for g,s,rawseg in zip(got["segments"],want,native):
        # The original Faster-Whisper forward segment provides the exact source oracle;
        # the actual Kotlin word timing rows had already been independently checked.
        rt=rawseg["tokens"]
        expected_tokens+=list(t for t in rt if t<50257)
        assert s["tokens"]==rt
        raw.append(SimpleNamespace(tokens=rt,start=s["start"],end=s["end"],
            words=[SimpleNamespace(word=w["word"],tokens=w["tokens"],start=w["start"],
                 end=w["end"],probability=w["probability"]) for w in s["words"]]))
        lines.append(f"S\t{g['start']}\t{g['end']}\t{','.join(map(str,rt))}")
        for w in g["words"]:
            lines.append(f"D\t{base64.b64encode(w['word'].encode()).decode()}\t{w['start']}\t{w['end']}\t{w['probability']}\t{','.join(map(str,w['ids']))}")
        lines.append("E")
batch=work/"actual-timeline-input.tsv";batch.write_text("\n".join(lines)+"\n")
out=work/"java-stable-probs.f32"
run=subprocess.run(["java","-cp",java_cp,"com.studiosubtitle.StableTimelineCli",str(source/"stable-silero.onnx"),
    str(pcm_path),str(work/"prepared-spans.tsv"),str(batch),str(out)],check=True,text=True,capture_output=True,timeout=180)
got_prob=np.fromfile(out,dtype="<f4")
assert len(got_prob)==len(prob)
for threshold in (.35,.25,.1):assert np.array_equal(prob<threshold,got_prob.astype(np.float64)<threshold),threshold
delta=float(np.max(np.abs(prob-got_prob)));print(f"ACTUAL_NATIVE_JAVA_SECOND_VAD {len(prob)} source windows, JIT max difference {delta:.9g}, all 3 masks exact",flush=True)

def words_to_dict(words):return [dict(word=w.word,tokens=list(w.tokens),start=float(w.start),end=float(w.end),
                                       probability=float(w.probability)) for w in words]
def snapshot(parts,meta=None):
    return [dict(start=float(s.start),end=float(s.end),tokens=s.tokens if meta is None else meta[id(s)],words=words_to_dict(s.words)) for s in parts]
restored=list(ns["restore_speech_timestamps"](raw,span_rows,16000))
want_restored=snapshot(restored)
result=ns["WhisperResult"]()
result.segments=[ns["Segment"](words=[dict(word=w.word,tokens=w.tokens,start=w.start,end=w.end,probability=w.probability) for w in s.words],
                          tokens=s.tokens,start=s.start,end=s.end,ignore_unused_args=True) for s in restored]
result._ignore_special_periods=False;result._regroup_history=""
meta={id(seg):s.tokens for seg,s in zip(result.segments,restored)}
result.reassign_ids();result.force_order()
times=[t for s in result.all_words_or_segments() for t in (s.start,s.end)]
assert all(a<=b for a,b in zip(times,times[1:]))
omitted=snapshot([s for s in result.segments if not s.has_words],meta)
result.remove_no_word_segments(any(s.has_words for s in result.segments))
want_ordered=snapshot(result.segments,meta)
starts=np.asarray([a for a,b in intervals]);ends=np.asarray([b for a,b in intervals])
for s in result.segments:s.suppress_silence(starts,ends,min_word_dur=.1,word_level=True,nonspeech_error=.1,use_word_position=True)
want_adjusted=snapshot(result.segments,meta)
def safe(segments):
    limit=source_samples/16000
    return all(0<=s["start"]<=s["end"]<=limit and all(0<=w["start"]<=w["end"]<=limit for w in s["words"]) for s in segments)
def ordered(segments):
    words=[w for s in segments for w in s["words"]]
    return all(a["end"]<=b["start"] for a,b in zip(words,words[1:]))
covered=expected_tokens==[i for s in want_adjusted for w in s["words"] for i in w["tokens"]]
bound=safe(want_restored+want_adjusted) and ordered(want_adjusted)
actual_stages=[source_words(result)]
calls=result.parse_regroup_algo("da",False);assert len(calls)==7
for i,(method,kwargs,msg) in enumerate(calls):
    method(**kwargs)
    if i>0:actual_stages.append(source_words(result))
final_segments=[dict(start=w[0]["start"],end=w[-1]["end"],words=w) for w in actual_stages[-1]]
group_complete=covered and not any(i<50257 for s in omitted for i in s["tokens"]) and expected_tokens==[i for s in final_segments for w in s["words"] for i in w["tokens"]]
group_bounds=bound and safe(final_segments) and ordered(final_segments)
def parse_words(s):
    words=[]
    if s:
        for line in s.split(";"):
            a,b,c,d,e=line.split(",")
            words.append(dict(word=base64.b64decode(a).decode(),tokens=[int(i) for i in b.split(".") if i],start=float(c),end=float(d),probability=float(e)))
    return words
got={k:[] for k in ("R","O","A","Z","M")};stages=[[] for _ in range(7)]
for line in run.stdout.splitlines():
    p=line.split("\t")
    if p[0] in ("R","O","A","Z"):got[p[0]].append(dict(start=float(p[1]),end=float(p[2]),tokens=[int(i) for i in p[3].split(",") if i],words=parse_words(p[4])))
    elif p[0]=="M":got["M"].append((float(p[1]),float(p[2])))
    elif p[0]=="Q":stages[int(p[1])].append(parse_words(p[2]))
    elif p[0]=="F":flags=[i=="true" for i in p[1:]]
    else:raise AssertionError(line)
assert got["M"]==intervals
def compare_words(a,b):
    assert len(a)==len(b)
    for x,y in zip(a,b):
        assert (x["word"],x["tokens"],x["start"],x["end"])==(y["word"],y["tokens"],y["start"],y["end"]),(x,y)
        np.testing.assert_allclose(x["probability"],y["probability"],atol=1e-7,rtol=0)
for tag,expected in (("R",want_restored),("O",want_ordered),("A",want_adjusted),("Z",omitted)):
    assert len(got[tag])==len(expected)
    for a,b in zip(got[tag],expected):
        assert (a["start"],a["end"],a["tokens"])==(b["start"],b["end"],b["tokens"]),(tag,a,b)
        compare_words(a["words"],b["words"])
for index,(a,b) in enumerate(zip(stages,actual_stages)):
    assert len(a)==len(b),(index,len(a),len(b))
    for x,y in zip(a,b):compare_words(x,y)
assert flags==[covered,bound,group_complete,group_bounds],(flags,[covered,bound,group_complete,group_bounds])
print(f"FASTER_ACTUAL_STABLE_TS_DEFAULT_REGROUP: {source_samples} original samples, {len(intervals)} exact silence intervals, "
      f"{sum(len(w) for w in actual_stages[0])} exact restored/silence-adjusted words, "
      f"{len(actual_stages[-1])} exact regrouped cues, all 7 stages exact, eligibility flags={flags}. "
      "No Japanese cleanup, subtitle export, app or device claim.",flush=True)
