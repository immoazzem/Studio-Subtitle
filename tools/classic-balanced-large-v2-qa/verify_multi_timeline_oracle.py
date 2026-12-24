"""Independent pinned upstream seek + full word-timing oracle for a real captured CTA1.
The capture's provenance must be separately established by actual run_large_v2_capture.py logs.
"""
import ast, hashlib, itertools, runpy, struct, sys, bisect
from pathlib import Path
from types import SimpleNamespace
from typing import List, Optional, Iterable
import numpy as np
import tokenizers
if sys.flags.optimize: raise SystemExit("Assertions required")
packet=Path("actual-neutral-int8.cta1").read_bytes(); samples=144000; frames=samples//160
assert samples%160==0 and 320<=samples<=480000
assert hashlib.sha256(packet).hexdigest()=="cc4bc8b72674df1e8b3717b6c36c3e8c34b27d0e6fabae87ceca367a3173f731"
for file,sha in [("tokenizer.py","d75bbd7f207fca9d61b2bae7388e32b046f43019"),("transcribe.py","51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558"),("vad.py","318583843df53dc878e95c4cc9cdd3c24bb0b17e")]:
    b=Path("upstream",file).read_bytes();assert hashlib.sha1(f"blob {len(b)}\0".encode()+b).hexdigest()==sha
for file,sha in [("vocabulary.txt","34ce3fe1c5041027b3f8d42912270993f986dbc4bb34cf27f951e34a1e453913"),("tokenizer.json","fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab")]:
    assert hashlib.sha256(Path("model",file).read_bytes()).hexdigest()==sha
magic,ctl_len,n,pairs=struct.unpack_from("<4sIII",packet);assert magic==b"CTA1"
magic2,flags,count,score,no_speech=struct.unpack_from("<4sIIff",packet,16);assert magic2==b"CTL1" and flags==0 and ctl_len==20+4*count
ids=list(struct.unpack_from("<"+"I"*count,packet,36));probs=list(struct.unpack_from("<"+"f"*n,packet,16+ctl_len))
offset=16+ctl_len+4*n;path=list(struct.iter_unpack("<II",packet[offset:]));assert len(path)==pairs
raw=tokenizers.Tokenizer.from_file("model/tokenizer.json");tok=runpy.run_path("upstream/tokenizer.py")["Tokenizer"](raw,True,task="transcribe",language="ja")
text=[t for t in ids if t<tok.eot];assert n==len(text)
tree=ast.parse(Path("upstream/transcribe.py").read_text())
ctx=dict(np=np,itertools=itertools,List=List,Optional=Optional,Iterable=Iterable,Segment=SimpleNamespace,bisect=bisect)
vad=ast.parse(Path("upstream/vad.py").read_text())
cls=next(n for n in vad.body if isinstance(n,ast.ClassDef) and n.name=="SpeechTimestampsMap")
exec(compile(ast.Module(body=[cls],type_ignores=[]),"pinned-vad.py","exec"),ctx)
for name in ["find_alignment","merge_punctuations","_split_segments_by_timestamps","add_word_timestamps","restore_speech_timestamps"]:
    fn=next(x for x in ast.walk(tree) if isinstance(x,ast.FunctionDef) and x.name==name)
    exec(compile(ast.Module(body=[fn],type_ignores=[]),"pinned.py","exec",flags=0x1000000,dont_inherit=True),ctx)
class CapturedAlignment:
    def align(self,enc,prompt,words,frame_count,*,median_filter_width):
        assert prompt==tok.sot_sequence and words==[text] and frame_count==frames and median_filter_width==7
        return [SimpleNamespace(alignments=path,text_token_probs=probs)]
self=SimpleNamespace(model=CapturedAlignment(),tokens_per_second=50,frames_per_second=100,time_precision=.02,input_stride=2)
self.find_alignment=lambda *a,**kw:ctx["find_alignment"](self,*a,**kw)
def clock(ms):return f"{ms//3600000:02d}:{ms//60000%60:02d}:{ms//1000%60:02d},{ms%1000:03d}"
def render(seek0,prior,chunks,number):
    segments,seek,terminal=ctx["_split_segments_by_timestamps"](self,tok,ids,seek0/100.,frames,frames/100.,seek0)
    assert seek==seek0+frames and terminal and [t for s in segments for t in s["tokens"] if t<tok.eot]==text
    ctx["add_word_timestamps"](self,[segments],tok,None,frames,'"' + "'“¿([{-",'"' + "'.。,，!！?？:：”)]}、",prior)
    objects=[SimpleNamespace(start=s["start"],end=s["end"],words=[SimpleNamespace(**w) for w in s["words"]],tokens=s["tokens"]) for s in segments]
    restored=list(ctx["restore_speech_timestamps"](objects,chunks,16000))
    cues=[(round(s.start*1000),round(s.end*1000),raw.decode([t for t in s.tokens if t<tok.eot])) for s in restored]
    assert all(0<=a<b and t.strip() for a,b,t in cues) and all(a[1]<=b[0] for a,b in zip(cues,cues[1:]))
    return ("\n\n".join(f"{i+number}\n{clock(a)} --> {clock(b)}\n{t}" for i,(a,b,t) in enumerate(cues))+"\n").encode(),[(a,b) for a,b,_ in cues]
cut,lead,gap=29439,32000,48000
expected,bounds=render(0,0.,[dict(start=lead,end=lead+cut),dict(start=lead+cut+gap,end=lead+144000+gap)],1)
actual=Path("multi-gap.srt").read_bytes()
assert actual==expected,(actual,expected)
print("PINNED_GAP_SRT_MATCH",bounds,hashlib.sha256(actual).hexdigest())
expected,bounds=render(3000,.8,[dict(start=0,end=480000),dict(start=512000,end=656000)],2)
actual=Path("multi-two.srt").read_bytes()
# First cue is explicitly synthetic; verify the real second-window portion byte-for-byte.
assert actual.split(b"\n\n",1)[1]==expected,(actual,expected)
print("PINNED_OFFSET_REAL_SRT_MATCH",bounds,hashlib.sha256(expected).hexdigest())
