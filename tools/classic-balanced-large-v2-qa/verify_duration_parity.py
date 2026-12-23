"""Independent oracle: execute pinned add_word_timestamps loop and capture before punctuation."""
import ast, copy, random, struct, subprocess, sys
from pathlib import Path
from typing import List
import numpy as np
tree=ast.parse(Path("upstream/transcribe.py").read_text())
func=next(n for n in ast.walk(tree) if isinstance(n,ast.FunctionDef) and n.name=="add_word_timestamps")
loop=next(n for n in func.body if isinstance(n,ast.For) and isinstance(n.target,ast.Name) and n.target.id=="alignment")
merge=next(n for n in tree.body if isinstance(n,ast.FunctionDef) and n.name=="merge_punctuations")
scope={"List":List}
exec(compile(ast.Module(body=[merge],type_ignores=[]),"pinned-transcribe.py","exec"),scope)
original_merge=scope["merge_punctuations"]
code=compile(ast.Module(body=[loop],type_ignores=[]),"pinned-transcribe.py","exec")
def case(items):
    pos=0; rows=[]
    for text,duration in items:
        rows.append((text,pos,pos+duration))
        pos+=duration
    return rows
cases=[[],case([("日本",0)]),case([("。",3000)]),case([("日本",100),("。",1000),("次",100),("話",100)]),case([("日本",100),("。",100),("次",1600),("話",100)]),case([("。",100),("！",1600),("話",100)]),case([("。",1600),("次",1600),("話",1600)]),case([("日本",100),("。",0),("次",0),("話",200)]),case([("日本",100),("。!",1000),("次",100),("話",100)]),case([("日本",100),("!！",1000),("次",100),("話",100)]),case([("日本",100),("",1000),("次",100),("話",100)])]
rng=random.Random(42)
for _ in range(400):
    ws=[(rng.choice(["日本","。","次","？","！","!！","。!","","a","😀"]),rng.choice([0,20,40,60,100,200,300,700,1400,1600,2000])) for _ in range(rng.randint(1,12))]
    cases.append(case(ws))
def encode(case):
    return "\t".join(f"{w.encode().hex()};{s};{e}" for w,s,e in case) or "-"
def bits(x): return struct.pack(">d",float(x)).hex()
def expected(case):
    rows=[dict(word=w,start=s/1000,end=e/1000,tokens=[i],probability=.5) for i,(w,s,e) in enumerate(case)]
    captured=[]
    def capture(alignment,prep,app):
        captured.extend(copy.deepcopy(alignment))
        original_merge(alignment,prep,app)
    context=dict(np=np,alignments=[rows],median_max_durations=[],merge_punctuations=capture,prepend_punctuations='"\'“¿([{-',append_punctuations='"\'.。,，!！?？:：”)]}、')
    exec(code,context)
    median,maxd=context["median_max_durations"][0]
    return "\t".join([bits(median),bits(maxd)]+[f"{bits(r['start'])};{bits(r['end'])}" for r in captured])
if len(sys.argv)==1: print(f"Prepared {len(cases)} exact oracle cases.")
else:
    p=subprocess.run(sys.argv[1:],input="\n".join(map(encode,cases))+"\n",text=True,capture_output=True,check=True)
    received=p.stdout.splitlines()
    assert len(received)==len(cases),(len(received),len(cases),p.stderr)
    for i,(case,got) in enumerate(zip(cases,received)):
        want=expected(case)
        assert got==want,(i,case,got,want)
    print(f"{len(cases)} exact IEEE-754 timing/median oracle cases matched.")
