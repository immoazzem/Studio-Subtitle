"""Independent pinned Faster-Whisper whole-slot allocation oracle."""
import ast, random, struct, subprocess, sys, copy
from pathlib import Path
from typing import List
import numpy as np
tree=ast.parse(Path("upstream/transcribe.py").read_text())
func=next(n for n in ast.walk(tree) if isinstance(n,ast.FunctionDef) and n.name=="add_word_timestamps")
loop=next(n for n in func.body if isinstance(n,ast.For) and getattr(n.target,"id",None)=="alignment")
alloc=next(n for n in ast.walk(func) if isinstance(n,ast.While) and "saved_tokens" in ast.unparse(n.test))
merge=next(n for n in tree.body if isinstance(n,ast.FunctionDef) and n.name=="merge_punctuations")
scope={"List":List}
exec(compile(ast.Module(body=[merge],type_ignores=[]),"pinned-transcribe.py","exec"),scope)
setup=compile(ast.Module(body=[loop],type_ignores=[]),"pinned-transcribe.py","exec")
allocate=compile(ast.Module(body=[alloc],type_ignores=[]),"pinned-transcribe.py","exec")
def case(groups,counts):
    pos=0; ids=0; rows=[]
    for word,length,duration in groups:
        rows.append(dict(word=word,start=pos/1000,end=(pos+duration)/1000,tokens=list(range(ids,ids+length)),probability=.5))
        pos+=duration; ids+=length
    assert sum(counts)==ids
    return rows,counts
cases=[case([],[]),case([], [0,0]),case([("日本",2,100),("。",1,200),("次",2,100)],[2,3]),case([(" (",1,20),("日本",2,100),("。",1,200),("次",2,100)],[1,1,1,1,2]),case([("日本",2,100),("。",1,200)],[3,0]),case([("日本",1,0),("！",1,1000),("次",1,100),("話",1,100)],[2,2]),case([("日本",1,20),("。",1,20),("！",1,20)],[1,1,1])]
rng=random.Random(43)
for i in range(250):
    g=[(rng.choice(["日本","。","次","！"," ("," [","語","？","😀","「","」"," 　("]),rng.randint(1,4),rng.choice([0,20,60,200,800,1400])) for _ in range(rng.randint(1,10))]
    n=sum(x[1] for x in g); cuts=sorted([0,n]+[rng.randint(0,n) for _ in range(rng.randint(0,5))])
    cases.append(case(g,[b-a for a,b in zip(cuts,cuts[1:])]))
def bits(v):return struct.pack(">d",float(v)).hex()
def encode(data):
    rows,counts=data
    ws="\t".join(f"{r['word'].encode().hex()};{round(r['start']*1000)};{round(r['end']*1000)};{len(r['tokens'])}" for r in rows)
    return ",".join(map(str,counts))+"|"+ws
def expected(data):
    rows,counts=copy.deepcopy(data)
    ctx=dict(np=np,alignments=[rows],median_max_durations=[],merge_punctuations=scope["merge_punctuations"],prepend_punctuations='"\'“¿([{-',append_punctuations='"\'.。,，!！?？:：”)]}、')
    exec(setup,ctx)
    med,maxd=ctx["median_max_durations"][0]
    out=[bits(med),bits(maxd)]
    out+=["S:"+r["word"].encode().hex()+":"+','.join(map(str,r["tokens"]))+":"+bits(r["start"])+":"+bits(r["end"]) for r in rows]
    ctx.update(word_index=0,segment_idx=0,time_offset=0,text_tokens_per_segment=[[list(range(n)) for n in counts]])
    req=cons=0
    for i,n in enumerate(counts):
        ctx.update(subsegment_idx=i,saved_tokens=0,words=[])
        start=ctx["word_index"]
        exec(allocate,ctx)
        end=ctx["word_index"]; saved=ctx["saved_tokens"]
        out.append(f"A:{req}:{req+n}:{cons}:{cons+saved}:{start}:{end}:"+','.join(w["word"].encode().hex() for w in ctx["words"]))
        req+=n;cons+=saved
    return "\t".join(out)
if len(sys.argv)==1: print(f"Prepared {len(cases)} exact allocation oracle cases")
else:
    p=subprocess.run(sys.argv[1:],input="\n".join(map(encode,cases))+"\n",text=True,capture_output=True,check=True)
    got=p.stdout.splitlines(); assert len(got)==len(cases),(len(got),len(cases),p.stderr)
    for i,(data,actual) in enumerate(zip(cases,got)):
        want=expected(data)
        assert actual==want,(i,data,actual,want)
    print(f"{len(cases)} allocation cases matched whole-slot IDs/text, adjusted timing bits, boundaries, visible words and counts.")
