"""Differential for pinned RepetitionCleaner *after* curated regular expressions."""
import ast, base64, collections, hashlib, logging, random, subprocess, sys
from dataclasses import dataclass, field
from pathlib import Path

def checked(path, sha):
    data=Path(path).read_bytes()
    assert hashlib.sha1(f"blob {len(data)}".encode()+b"\0"+data).hexdigest()==sha
    return ast.parse(data)

def load_class(tree, name, env):
    node=next(n for n in tree.body if isinstance(n,ast.ClassDef) and n.name==name)
    exec(compile(ast.Module(body=[node],type_ignores=[]),"<pinned source>","exec",flags=0x1000000,dont_inherit=True),env)
    return env[name]

logging.disable(logging.CRITICAL)
constants=load_class(checked(sys.argv[2],"67b713f90069a4b1943e398400bd74eec6de41d9"),
                     "RepetitionConstants",{"dataclass":dataclass,"field":field})()
assert (constants.GENERIC_REPETITION_COVERAGE_THRESHOLD,constants.GENERIC_REPETITION_MIN_OCCURRENCES,
        constants.MAX_SUBTITLE_TEXT_LENGTH)==(.5,3,200)
cls=load_class(checked(sys.argv[1],"611bdb5c38d465923a3423c742d0e4610fd657e4"),
               "RepetitionCleaner",{"logger":logging.getLogger("repetition")})
reference=cls.__new__(cls)
reference.constants=constants
reference.cleaning_patterns=[]  # Explicit phase boundary; unavailable curated patterns are NOT passed off as parity.
rng=random.Random(12802)
jp="今日は晴れたり夕方に雨が降ったりしますので傘を持って図書館へ行こう。"
unique="".join(chr(0x4e00+i) for i in range(240))
cases=["", " \u0085\u3000", "\u001c 明日は雪です。\u0085",
       "うん、うん。そうですね。", "雲、雲が流れる。", "！？……！？", "𠮷野で散歩した。",
       "天気"*20, "天気"*20+"雪", "天気"*11+unique[:22], "天気"*11+unique[:23],
       "朝、晴れ。"*12, "𠮷野"*22, "🌥️、🌥️。", "。"*60,
       unique[:199],unique[:200],unique[:201],unique[:149]+"。"+unique[149:],
       unique[:150]+"。"+unique[150:],unique[:154]+"。"+unique[154:179]+"、"+unique[179:],
       unique[:149]+"。"+unique[149:179]+"、"+unique[179:],
       "𠮷" + unique[:198]+"。"+unique[198:], jp]
alphabet="天気山川晴雲図書館図書室🌥𠮷々゛。、「」\n\u3000\u001c\u0085"
for _ in range(520):
    motif="".join(rng.choices(alphabet,k=rng.randrange(1,57)))
    fill="".join(rng.choices(alphabet,k=rng.randrange(0,245)))
    n=rng.randrange(14)
    build=rng.randrange(4)
    cases.append([motif*n+fill,fill+motif*n,(motif+fill[:2])*n+fill,fill[:5]+motif*n+fill[5:]][build])
def b64(s): return base64.b64encode(s.encode()).decode()
want, changes=[],collections.Counter()
for src in cases:
    out,mods=reference.clean_repetitions(src)
    want.append("|".join([b64(out)]+[part for m in mods for part in (m["type"],b64(m["original"]),b64(m["modified"]))]))
    changes.update(m["type"] for m in mods)
for s in cases[3:7]:
    assert reference.clean_repetitions(s)==(s,[])
assert set(changes)=={"generic_repetition_safety_net","length_limit_truncation"}
got=subprocess.run(sys.argv[3:],input="\n".join(map(b64,cases))+"\n",text=True,capture_output=True,check=True).stdout.splitlines()
assert len(got)==len(want),(len(got),len(want))
assert got==want,next((i for i,(a,b) in enumerate(zip(got,want)) if a!=b),None)
print(f"CLASSIC_REPETITION_TAIL_PASS cases={len(cases)} changes={dict(changes)}")
