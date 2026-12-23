"""Independent pinned upstream seek + full word-timing oracle for a real captured CTA1.
The capture's provenance must be separately established by actual run_large_v2_capture.py logs.
"""
import ast, hashlib, itertools, runpy, struct, sys
from pathlib import Path
from types import SimpleNamespace
from typing import List
import numpy as np
import tokenizers
if len(sys.argv)!=5: raise SystemExit("Usage: verify_real_capture_oracle.py CAPTURE SAMPLES ACTUAL_SRT EXPECTED_CAPTURE_SHA256")
packet=Path(sys.argv[1]).read_bytes(); samples=int(sys.argv[2]); frames=samples//160
assert samples%160==0 and 320<=samples<=480000
assert hashlib.sha256(packet).hexdigest()==sys.argv[4]
for file,sha in [("tokenizer.py","d75bbd7f207fca9d61b2bae7388e32b046f43019"),("transcribe.py","51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558")]:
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
ctx=dict(np=np,itertools=itertools,List=List)
for name in ["find_alignment","merge_punctuations","_split_segments_by_timestamps","add_word_timestamps"]:
    fn=next(x for x in ast.walk(tree) if isinstance(x,ast.FunctionDef) and x.name==name)
    exec(compile(ast.Module(body=[fn],type_ignores=[]),"pinned.py","exec",flags=0x1000000,dont_inherit=True),ctx)
class CapturedAlignment:
    def align(self,enc,prompt,words,frame_count,*,median_filter_width):
        assert prompt==tok.sot_sequence and words==[text] and frame_count==frames and median_filter_width==7
        return [SimpleNamespace(alignments=path,text_token_probs=probs)]
self=SimpleNamespace(model=CapturedAlignment(),tokens_per_second=50,frames_per_second=100,time_precision=.02,input_stride=2)
self.find_alignment=lambda *a,**kw:ctx["find_alignment"](self,*a,**kw)
segments,seek,terminal=ctx["_split_segments_by_timestamps"](self,tok,ids,0.,frames,frames/100.,0)
assert seek==frames and terminal and [t for s in segments for t in s["tokens"] if t<tok.eot]==text
ctx["add_word_timestamps"](self,[segments],tok,None,frames,'"\'“¿([{-','"\'.。,，!！?？:：”)]}、',0.)
def clock(ms):return f"{ms//3600000:02d}:{ms//60000%60:02d}:{ms//1000%60:02d},{ms%1000:03d}"
cues=[(round(s["start"]*1000),round(s["end"]*1000),raw.decode([t for t in s["tokens"] if t<tok.eot])) for s in segments]
assert all(0<=s<e<=samples/16 and t.strip() for s,e,t in cues)
assert all(a[1]<=b[0] for a,b in zip(cues,cues[1:]))
expected=("\n\n".join(f"{i+1}\n{clock(s)} --> {clock(e)}\n{t}" for i,(s,e,t) in enumerate(cues))+"\n").encode()
actual=Path(sys.argv[3]).read_bytes();assert actual==expected,(actual,expected)
print(f"PINNED_REAL_CAPTURE_ORACLE_MATCH cues={len(cues)} text_tokens={n} pairs={pairs} bounds_ms={[(s,e) for s,e,_ in cues]} sha256={hashlib.sha256(actual).hexdigest()}")
