"""Independent oracle for pinned Faster-Whisper punctuation merging, host QA."""
import ast, copy, random, subprocess, sys
from pathlib import Path
from typing import List

tree=ast.parse(Path("upstream/transcribe.py").read_text())
func=next(n for n in tree.body if isinstance(n,ast.FunctionDef) and n.name=="merge_punctuations")
scope={"List":List}
exec(compile(ast.Module(body=[func],type_ignores=[]),"pinned-transcribe.py","exec"),scope)
merge=scope["merge_punctuations"]
pre="\"'“¿([{-"
post="\"'.。,，!！?？:：”)]}、"
cases=[[],["日本"],["日本","。"],[" (","日本","。"],[" ("," [","日本","。","！"],[" ( ","日本"],["日本 ","。"],["日本","。!"],["日本",""],[" ","日本"],[" \x1f(","日本"],[" \u00a0(","日本"],[" \u2007(","日本"],[" \u202f(","日本"],[" \u0085(","日本"],[" \u200b(","日本"],["日本","、","。","次"],["日本","「","東京","」"],["日本","😀","！"]]
pool=["日本","東京","次","あ","😀","空 "," 。"," ("," ["," -"," \"","'","。","！","。!","、","）","(","]","”","「","」",""," ","  ("," ("," ​("]
rng=random.Random(43)
for _ in range(200):
    cases.append([rng.choice(pool) for _ in range(rng.randint(0,15))])

def line(words):
    return "\t".join(w.encode().hex() for w in words) if words else "-"
def out(rows):
    return "\t".join(f"{r['word'].encode().hex()};{','.join(map(str,r['tokens']))};{r['start']};{r['end']};{r['probability']}" for r in rows) if rows else "-"
def base(words):
    return [dict(word=w,tokens=[i*2+1,i*2+2],start=i*20,end=i*20+20,probability=(i%7+1)/8) for i,w in enumerate(words)]
expected=[]
for words in cases:
    rows=base(words)
    merge(rows,pre,post)
    expected.append(rows)
if len(sys.argv)==1:
    print(f"Prepared {len(cases)} exact oracle cases from pinned AST.")
else:
    proc=subprocess.run(sys.argv[1:],input="\n".join(line(w) for w in cases)+"\n",text=True,capture_output=True,check=True)
    actual=proc.stdout.splitlines()
    assert len(actual)==len(expected),(len(actual),len(expected),proc.stderr)
    for i,(received,rows) in enumerate(zip(actual,expected)):
        assert received==out(rows),(i,cases[i],received,out(rows))
    print(f"{len(cases)} exact punctuation slot cases matched text, IDs, times and confidence.")
