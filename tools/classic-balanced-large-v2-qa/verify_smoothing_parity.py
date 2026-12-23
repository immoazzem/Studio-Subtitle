"""Independent exact pinned add_word_timestamps smoothing oracle (synthetic data)."""
import ast, copy, random, struct, subprocess, sys
from pathlib import Path
from typing import List
from types import SimpleNamespace
import numpy as np
tree=ast.parse(Path("upstream/transcribe.py").read_text())
func=next(n for n in ast.walk(tree) if isinstance(n,ast.FunctionDef) and n.name=="add_word_timestamps")
loop=next(n for n in func.body if isinstance(n,ast.For) and getattr(n.target,"id",None)=="alignment")
smooth=next(n for n in func.body if isinstance(n,ast.For) and isinstance(n.target,ast.Tuple) and any(getattr(e,"id",None)=="segment_idx" for e in n.target.elts))
merge=next(n for n in tree.body if isinstance(n,ast.FunctionDef) and n.name=="merge_punctuations")
scope={"List":List}
exec(compile(ast.Module(body=[merge],type_ignores=[]),"pinned-transcribe.py","exec"),scope)
code=compile(ast.Module(body=[loop,smooth],type_ignores=[]),"pinned-transcribe.py","exec")
def case(groups,counts,seek=0,last=0,bounds=None):
    pos=0; ids=0; rows=[]
    for word,length,duration in groups:
        rows.append(dict(word=word,start=pos/1000,end=(pos+duration)/1000,tokens=list(range(ids,ids+length)),probability=.5))
        pos+=duration; ids+=length
    assert sum(counts)==ids
    if bounds is None:
        bounds=[(seek+i*pos//max(1,10*len(counts)),seek+(i+1)*pos//max(1,10*len(counts))) for i in range(len(counts))]
    return rows,counts,seek,last,bounds
cases=[case([],[]),case([], [0,0],1000,9.0),case([("日本",2,100),("。",1,200),("次",2,100)],[2,3],1003,8.0),case([(" (",1,20),("日本",2,100),("。",1,200),("次",2,100)],[1,1,1,1,2]),case([("日本",1,4000),("次",1,3000),("話",1,200),("語",1,200),("字",1,200)],[2,3],2000,1.0,[(2050,2600),(2600,2760)]),case([("日本",1,4000),("次",1,3000),("話",1,200),("語",1,200),("字",1,200)],[5],0,0,[(50,700)]),case([("日本",1,0),("次",1,0)],[1,1],1,0)]
rng=random.Random(45)
for i in range(350):
    g=[(rng.choice(["日本","。","次","！"," ("," [","語","？","😀","「","」"]),rng.randint(1,3),rng.choice([0,20,60,200,800,1400,3000])) for _ in range(rng.randint(1,9))]
    n=sum(x[1] for x in g); cuts=sorted([0,n]+[rng.randint(0,n) for _ in range(rng.randint(0,5))])
    seek=rng.randint(0,600000); end=seek+sum(x[2] for x in g)//10
    bc=sorted([seek,end]+[rng.randint(seek,end) for _ in range(len(cuts)-2)])
    cases.append(case(g,[b-a for a,b in zip(cuts,cuts[1:])],seek,max(0,seek/100-rng.uniform(0,8)),list(zip(bc,bc[1:]))))
def bits(v): return struct.pack(">d",float(v)).hex()
def encode(data):
    rows,counts,seek,last,bounds=data
    ws="\t".join(f"{r['word'].encode().hex()};{round(r['start']*1000)};{round(r['end']*1000)};{len(r['tokens'])}" for r in rows)
    return f"{seek};{last}|"+",".join(f"{n}:{a}:{b}" for n,(a,b) in zip(counts,bounds))+"|"+ws
def expected(data):
    rows,counts,seek,last,bounds=copy.deepcopy(data)
    segments=[[dict(seek=seek,start=a/100,end=b/100) for a,b in bounds]] if bounds else []
    if not bounds: return bits(last)
    ctx=dict(np=np,alignments=[rows],median_max_durations=[],merge_punctuations=scope["merge_punctuations"],prepend_punctuations='"\'“¿([{-',append_punctuations='"\'.。,，!！?？:：”)]}、',segments=segments,text_tokens_per_segment=[[list(range(n)) for n in counts]],last_speech_timestamp=last,self=SimpleNamespace(frames_per_second=100))
    exec(code,ctx)
    out=[bits(ctx["last_speech_timestamp"])]
    for s in segments[0]:
        out.append("S:"+bits(s["start"])+":"+bits(s["end"]))
        for r in s["words"]:
            out.append("W:"+r["word"].encode().hex()+":"+bits(r["start"])+":"+bits(r["end"])+":"+bits(r["probability"]))
    return "\t".join(out)
if len(sys.argv)==1: print(f"Prepared {len(cases)} smoothing cases")
else:
    p=subprocess.run(sys.argv[1:],input="\n".join(map(encode,cases))+"\n",text=True,capture_output=True,check=True)
    got=p.stdout.splitlines(); assert len(got)==len(cases),(len(got),len(cases),p.stderr)
    for i,(data,actual) in enumerate(zip(cases,got)):
        want=expected(data)
        assert actual==want,(i,data,actual,want)
    print(f"{len(cases)} smoothing cases matched final segment/word timing and confidence bits, last speech and text.")
