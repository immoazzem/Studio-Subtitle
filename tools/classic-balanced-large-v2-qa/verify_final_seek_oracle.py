"""Test the actual pinned nonterminal measured-seek block, not a reimplemented oracle."""
import ast,hashlib,sys,random,subprocess
from pathlib import Path
from types import SimpleNamespace
if sys.flags.optimize:raise SystemExit("Assertions required")
src=Path("transcribe.py").read_bytes()
assert hashlib.sha1(f"blob {len(src)}\0".encode()+src).hexdigest()=="51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558"
tree=ast.parse(src)
matches=[n for n in ast.walk(tree) if isinstance(n,ast.If) and ast.unparse(n.test)=="not single_timestamp_ending" and any(isinstance(x,ast.Assign) and ast.unparse(x.targets[0])=="last_word_end" for x in n.body)]
assert len(matches)==1
code=compile(ast.Module(body=matches,type_ignores=[]),"pinned","exec")
rng=random.Random(2471);cases=[]
for i in range(512):
    seek=rng.randint(0,8_600_000);frames=rng.randint(2,3000);terminal=i%4==0
    tentative=frames if terminal else rng.randint(1,frames)
    # exact centisecond and half-centisecond ends inside real window
    offset=seek/100
    end=(seek+rng.randint(1,frames))/100 if i%3 else (seek+rng.randint(1,frames-1)+.5)/100
    cases.append((seek,frames,tentative,terminal,end))
cases.extend([(0,200,100,False,1.125),(0,200,100,False,1.375),(3000,201,100,False,30.8),(3000,201,201,False,30.8),(3000,900,900,True,38.98),(100,20,10,False,1.0)])
bad=[(0,200,100,False,.004),(0,200,100,False,2.1),(0,200,100,True,1.0),(0,1,1,False,.01),(0,200,0,False,1.0),(0,200,100,False,float("nan"))]
rows="".join(f"{s} {f} {t} {int(term)} {e if e==e else 'NaN'}\n" for s,f,t,term,e in cases+bad)
p=subprocess.run(sys.argv[1:] or ["java","-cp","timing-cli.jar:final.jar:../studio-long-qa/compiler/*","com.studiosubtitle.CommittedFinalSeekCli"],input=rows,capture_output=True,text=True,check=True)
out=p.stdout.splitlines();assert len(out)==len(cases)+len(bad)
for i,(s,f,t,term,e) in enumerate(cases):
    ctx=dict(single_timestamp_ending=term,seek=s+t,time_offset=s/100,self=SimpleNamespace(frames_per_second=100),current_segments=[],get_end=lambda _:e)
    exec(code,ctx)
    assert s<ctx["seek"]<=s+f
    assert int(out[i])==ctx["seek"], (cases[i],out[i],ctx["seek"])
assert all(x=="REJECT" for x in out[len(cases):])
print(f"PINNED_MEASURED_SEEK_MATCH {len(cases)} exact cases / {len(bad)} fail-closed rejects")
