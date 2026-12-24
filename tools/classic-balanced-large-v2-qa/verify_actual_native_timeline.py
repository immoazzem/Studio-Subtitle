"""Independent pinned desktop processing oracle for actual native CTA2 metadata.
Capture serialization is from real native-decoded parsed metadata, not a second
acoustic inference. This checks timing and text coverage, not acoustic accuracy.
"""
import ast, hashlib, itertools, runpy, struct, sys, bisect
from pathlib import Path
from types import SimpleNamespace
from typing import List, Optional, Iterable
import numpy as np
import tokenizers
if sys.flags.optimize or len(sys.argv) not in (3,4) or sys.argv[1] not in ("short","multi","distinct") or (len(sys.argv)==4 and sys.argv[3]!="--prefix-only"):
    raise SystemExit("Usage: verify_actual_native_timeline.py short|multi|distinct CAPTURE_DIR (no -O)")
mode,root=sys.argv[1],Path(sys.argv[2]);prefix_only=len(sys.argv)==4
for f,h in [("tokenizer.py","d75bbd7f207fca9d61b2bae7388e32b046f43019"),("transcribe.py","51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558"),("vad.py","318583843df53dc878e95c4cc9cdd3c24bb0b17e")]:
    b=Path("upstream",f).read_bytes();assert hashlib.sha1(f"blob {len(b)}\0".encode()+b).hexdigest()==h
for f,h in [("vocabulary.txt","34ce3fe1c5041027b3f8d42912270993f986dbc4bb34cf27f951e34a1e453913"),("tokenizer.json","fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab")]:
    assert hashlib.sha256(Path("model",f).read_bytes()).hexdigest()==h
raw=tokenizers.Tokenizer.from_file("model/tokenizer.json")
tok=runpy.run_path("upstream/tokenizer.py")["Tokenizer"](raw,True,task="transcribe",language="ja")
ctx=dict(np=np,itertools=itertools,List=List,Optional=Optional,Iterable=Iterable,Segment=SimpleNamespace,bisect=bisect)
for file,names in [("vad.py",["SpeechTimestampsMap"]),("transcribe.py",["find_alignment","merge_punctuations","_split_segments_by_timestamps","add_word_timestamps","restore_speech_timestamps"])]:
    tree=ast.parse(Path("upstream",file).read_bytes())
    for name in names:
        node=next(x for x in ast.walk(tree) if isinstance(x,(ast.FunctionDef,ast.ClassDef)) and x.name==name)
        exec(compile(ast.Module(body=[node],type_ignores=[]),"pinned","exec",flags=0x1000000,dont_inherit=True),ctx)
class Capture:
    def __init__(self,selected,frames,path,probs):self.selected,self.frames,self.path,self.probs=selected,frames,path,probs
    def align(self,enc,prompt,words,frame_count,*,median_filter_width):
        assert prompt==tok.sot_sequence and words==[self.selected] and frame_count==self.frames and median_filter_width==7
        return [SimpleNamespace(alignments=self.path,text_token_probs=self.probs)]
seek=0;last=0.;pending=[];segments_out=[];tokens_total=0
total={"short":900,"multi":3900,"distinct":4305}[mode]
paths=sorted(root.glob("window-*.cta2"),key=lambda p:int(p.stem.split("-")[-1]))
assert paths
for i,f in enumerate(paths):
    assert f.stem==f"window-{i+1}"
    b=f.read_bytes();magic,ctl,frames,flags,tentative,accepted,n,pairs=struct.unpack_from("<4sIIIIIII",b)
    assert magic==b"CTA2" and flags in (1,3) and frames==min(3000,total-seek)
    magic2,cap,count,score,no_speech=struct.unpack_from("<4sIIff",b,32)
    assert magic2==b"CTL1" and cap==0 and ctl==20+4*count and len(b)==32+ctl+4*n+8*pairs
    ids=list(struct.unpack_from("<"+"I"*count,b,52))
    probs=list(struct.unpack_from("<"+"f"*n,b,32+ctl))
    path=list(struct.iter_unpack("<II",b[32+ctl+4*n:]))
    self=SimpleNamespace(model=None,tokens_per_second=50,frames_per_second=100,time_precision=.02,input_stride=2)
    segs,next_seek,terminal=ctx["_split_segments_by_timestamps"](self,tok,ids,seek/100.,frames,frames/100.,seek)
    text=[t for s in segs for t in s["tokens"] if t<tok.eot]
    full=[t for t in ids if t<tok.eot]
    assert accepted==n==len(text)>0 and full[:n]==text and text[:len(pending)]==pending and terminal==(flags==3) and next_seek==seek+tentative
    assert path[0]==(0,0) and path[-1]==(n,frames//2-1)
    self.model=Capture(text,frames,path,probs);self.find_alignment=lambda *a,**kw:ctx["find_alignment"](self,*a,**kw)
    ctx["add_word_timestamps"](self,[segs],tok,None,frames,'"' + "'“¿([{-",'"' + "'.。,，!！?？:：”)]}、",last)
    all_words=[w for s in segs for w in s.get("words",[])]
    assert all_words
    last=all_words[-1]["end"]
    if not terminal and last>seek/100.:next_seek=round(last*100)
    assert seek<next_seek<=total
    pending=full[n:];seek=next_seek;tokens_total+=n
    segments_out.extend(SimpleNamespace(start=s["start"],end=s["end"],words=[SimpleNamespace(**w) for w in s["words"]],tokens=s["tokens"]) for s in segs if s.get("words"))
    print("PINNED_NATIVE_WINDOW",i+1,"next",seek,"accepted",n,"pending",len(pending),"terminal",terminal)
if prefix_only:
    assert seek<total and not (root/"actual.srt").exists()
    print("PINNED_PARTIAL_NATIVE_METADATA_MATCH",len(paths),"windows",tokens_total,"committed tokens",seek,"of",total,"frames; no SRT")
    raise SystemExit(0)
assert seek==total and not pending
chunks=[dict(start=0,end=total*160)] if mode!="multi" else [dict(start=0,end=480000),dict(start=512000,end=656000)]
restored=list(ctx["restore_speech_timestamps"](segments_out,chunks,16000))
cues=[(round(s.start*1000),round(s.end*1000),raw.decode([t for t in s.tokens if t<tok.eot])) for s in restored]
assert all(0<=a<b<=chunks[-1]["end"]//16 and t.strip() for a,b,t in cues)
assert all(a[1]<=b[0] for a,b in zip(cues,cues[1:]))
def clock(ms):return f"{ms//3600000:02d}:{ms//60000%60:02d}:{ms//1000%60:02d},{ms%1000:03d}"
expected=("\n\n".join(f"{i+1}\n{clock(a)} --> {clock(b)}\n{t}" for i,(a,b,t) in enumerate(cues))+"\n").encode()
actual=(root/"actual.srt").read_bytes();assert actual==expected,(actual,expected)
print("PINNED_ACTUAL_NATIVE_SRT_MATCH",len(cues),"cues",tokens_total,"tokens",hashlib.sha256(actual).hexdigest(),[(a,b) for a,b,_ in cues])
