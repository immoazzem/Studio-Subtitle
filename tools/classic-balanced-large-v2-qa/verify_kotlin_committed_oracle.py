"""Native selection vs exact pinned Faster-Whisper split, no acoustics or invented DTW."""
import ast,hashlib,random,struct,subprocess,sys
from pathlib import Path
from types import SimpleNamespace
if sys.flags.optimize:raise SystemExit("Assertions required")
src=Path("transcribe.py").read_bytes()
assert hashlib.sha1(f"blob {len(src)}\0".encode()+src).hexdigest()=="51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558"
tree=ast.parse(src)
fn=next(n for n in ast.walk(tree) if isinstance(n,ast.FunctionDef) and n.name=="_split_segments_by_timestamps")
ctx={}
exec(compile(ast.Module(body=[fn],type_ignores=[]),"pinned","exec",flags=0x1000000,dont_inherit=True),ctx)
split=ctx[fn.name]; engine=SimpleNamespace(time_precision=.02,input_stride=2)
tokenizer=SimpleNamespace(timestamp_begin=50364)
rng=random.Random(5484)
cases=[]
# Valid sequences with 1-4 completed spans, terminal or synthetically unfinished,
# varied frame extents and nonzero gap between segment timestamps.
for i in range(250):
    count=rng.randint(1,4); frames=rng.randint(20,3000)
    if frames//2<2*count+3:frames=40
    pts=sorted(rng.sample(range(frames//2+1),2*count))
    ids=[]
    for j in range(count):
        a,b=pts[2*j:2*j+2]
        ids.extend([50364+a,*[rng.randrange(50257) for _ in range(rng.randint(1,7))],50364+b])
    if i%2 and count>1:ids.pop()
    cases.append((frames,ids))
for n in range(1,30):
    cases.extend([(99,list(range(n))), (100,[50364,*range(n)]),(101,[50364,*range(n),50414])])
raw=Path("actual-neutral-int8.cta1").read_bytes()
assert hashlib.sha256(raw).hexdigest()=="cc4bc8b72674df1e8b3717b6c36c3e8c34b27d0e6fabae87ceca367a3173f731"
n=struct.unpack_from("<I",raw,24)[0];ids=list(struct.unpack_from("<"+"I"*n,raw,36))
cases.extend([(900,ids),(900,ids[:-1]),(2,[])])
# Negative inputs intentionally stricter than upstream permissive slice logic.
bad=[(0,[50364,1]),(3001,[1]),(200,[50364,1,50364,50364,2]),(200,[50364,1,50464,50414,2]),
     (200,[1,50414,50414,2]),(200,[50364,1,50414,50414,50266]),(200,[50364,1,50564]),(8,[50364,50368])]
lines="".join(f"{f} {len(ids)} "+" ".join(map(str,ids))+"\n" for f,ids in cases+bad)
p=subprocess.run(["java","-cp","final.jar:../studio-long-qa/compiler/*","com.studiosubtitle.CommittedPlanCli"],input=lines,text=True,capture_output=True,check=True)
rows=p.stdout.splitlines();assert len(rows)==len(cases)+len(bad)
for idx,((frames,tokens),line) in enumerate(zip(cases,rows)):
    segs,nxt,terminal=split(engine,tokenizer,tokens,0.,frames,frames/100.,0)
    accepted=[t for s in segs for t in s["tokens"] if t<50257]
    full=[t for t in tokens if t<50257];pending=full[len(accepted):]
    expected=[nxt,int(terminal),len(accepted),*accepted,len(pending),*pending]
    assert line!="REJECT" and list(map(int,line.split()))==expected,(idx,tokens,line,expected)
assert all(x=="REJECT" for x in rows[len(cases):])
print(f"PINNED_SPLIT_ORACLE_MATCH {len(cases)} valid cases / {len(bad)} strict rejection cases")
