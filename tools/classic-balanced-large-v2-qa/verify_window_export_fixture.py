"""Independent expected text/timing from pinned tokenizer + actual Python alignment/smoothing; legal synthetic DTW."""
import ast, hashlib, runpy, subprocess, sys
from pathlib import Path
from types import SimpleNamespace
from typing import List
import numpy as np
import tokenizers
for name,sha in [("vocabulary.txt","34ce3fe1c5041027b3f8d42912270993f986dbc4bb34cf27f951e34a1e453913"),("tokenizer.json","fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab")]:
    assert hashlib.sha256(Path("model",name).read_bytes()).hexdigest()==sha
for name,sha in [("transcribe.py","51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558"),("tokenizer.py","d75bbd7f207fca9d61b2bae7388e32b046f43019")]:
    b=Path("upstream",name).read_bytes();assert hashlib.sha1(f"blob {len(b)}\0".encode()+b).hexdigest()==sha
raw=tokenizers.Tokenizer.from_file("model/tokenizer.json")
tok=runpy.run_path("upstream/tokenizer.py")["Tokenizer"](raw,True,task="transcribe",language="ja")
tree=ast.parse(Path("upstream/transcribe.py").read_text())
fn=next(n for n in ast.walk(tree) if isinstance(n,ast.FunctionDef) and n.name=="find_alignment")
merge=next(n for n in tree.body if isinstance(n,ast.FunctionDef) and n.name=="merge_punctuations")
f=next(n for n in ast.walk(tree) if isinstance(n,ast.FunctionDef) and n.name=="add_word_timestamps")
ctx=dict(np=np,List=List)
exec(compile(ast.Module(body=[fn,merge],type_ignores=[]),"pinned.py","exec",flags=0x1000000,dont_inherit=True),ctx)
ids1=tok.encode("こんにちは。");ids2=tok.encode("おはよう。")
ids=ids1+ids2
assert ids==[38088,1543,6117,3065,17010,1543]
jumps=[0,20,49,65,80,90,99]
path=[(r,c) for r in range(6) for c in range(jumps[r],jumps[r+1])]+[(6,99)]
class Fake:
    def align(self,*args,**kwargs):return [SimpleNamespace(alignments=path,text_token_probs=[.5]*len(ids))]
words,=ctx["find_alignment"](SimpleNamespace(model=Fake(),tokens_per_second=50),tok,[ids],None,200)
setup=next(n for n in f.body if isinstance(n,ast.For) and getattr(n.target,"id",None)=="alignment")
smooth=next(n for n in f.body if isinstance(n,ast.For) and isinstance(n.target,ast.Tuple) and any(getattr(e,"id",None)=="segment_idx" for e in n.target.elts))
segments=[[dict(seek=0,start=0.,end=1.),dict(seek=0,start=1.,end=2.)]]
ctx.update(alignments=[words],median_max_durations=[],prepend_punctuations='"\'“¿([{-',append_punctuations='"\'.。,，!！?？:：”)]}、',segments=segments,text_tokens_per_segment=[[ids1,ids2]],last_speech_timestamp=0.,self=SimpleNamespace(frames_per_second=100))
exec(compile(ast.Module(body=[setup,smooth],type_ignores=[]),"pinned.py","exec"),ctx)
def clock(ms):return f"{ms//3600000:02d}:{ms//60000%60:02d}:{ms//1000%60:02d},{ms%1000:03d}"
expected="\n\n".join(f"{i+1}\n{clock(round(s['start']*1000))} --> {clock(round(s['end']*1000))}\n{raw.decode(t)}" for i,(s,t) in enumerate(zip(segments[0],[ids1,ids2])))+"\n"
if len(sys.argv)==1: print(expected)
else:
    proc=subprocess.run(sys.argv[1:],capture_output=True,text=True,check=True)
    assert proc.stdout==expected,(proc.stdout,expected)
    print("Pinned real vocabulary + synthetic legal CTA1 fixture: byte-exact two-cue SRT.")
