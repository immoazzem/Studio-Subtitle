"""Differential for the complete pinned RepetitionCleaner, including regex VERSION0."""
import ast, base64, collections, hashlib, logging, random, subprocess, sys
from dataclasses import dataclass, field
from pathlib import Path
from importlib.metadata import version
import regex
assert version('regex')=='2025.11.3' and regex.DEFAULT_VERSION==regex.VERSION0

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
               "RepetitionCleaner",{"logger":logging.getLogger("repetition"),"regex":regex})
reference=cls(constants)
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
units=["朝！","ハッ","野鳥、","鳥、 ","あ　","やああ","き゛","あ〜","夏〜、","晴れ…。","明日！","𠮷①。","\u001c雪、","雪\u0085","𑼂𐐀\u2007","雪！！！","！？"]
separators=["","、",",","！","!","。","・","ー","〜","…","\n","\r\n","\u0085","\u2007","\u001c","   "]
cases.extend([unit*n for unit in units for n in range(1,10)])
for unit in units:
    for separator in separators:
        cases.extend([(unit+separator)*n+"晴" for n in (2,3,4,5)])
cases.extend(["晴"*4096,"あ"*4096,"\u3000"*4096,"天"+" "*4094+"日","天気！"*1365+"雪","晴、"*2048,
              "あ\n"*2048,"夜。"*2048,"𠮷"*4096,"𠮷\u2007"*2048,"𑼂𐐀\t"*1365,"春"+"！"*4095])
cases.extend(["花。花。花。","花、花、花、","花、花、","雪\u0085雪\u0085雪\u0085雪\u0085","え〜〜〜〜、夕暮れ","よーーー","よーーーー","あ\n\u0085あ\nあ\tあ","あらららら。"])
for _ in range(520):
    motif="".join(rng.choices(alphabet,k=rng.randrange(1,57)))
    fill="".join(rng.choices(alphabet,k=rng.randrange(0,245)))
    n=rng.randrange(14)
    build=rng.randrange(4)
    cases.append([motif*n+fill,fill+motif*n,(motif+fill[:2])*n+fill,fill[:5]+motif*n+fill[5:]][build])
def b64(s): return base64.b64encode(s.encode()).decode()
want, changes=[],collections.Counter()
all_rules=reference.cleaning_patterns
isolated=[("prefix_plus_char","あらららら。"),("prefix_plus_char","あららら。"),
          ("single_char_whitespace_flood","あ\n\u0085あ\nあ\tあ。"),
          ("vowel_extension","え〜〜〜〜、夕暮れ"),("vowel_extension","え〜〜〜、夕暮れ")]
for mode,src in [("",s) for s in cases]+isolated:
    reference.cleaning_patterns=all_rules if not mode else [r for r in all_rules if r[0]==mode]
    out,mods=reference.clean_repetitions(src)
    want.append("|".join([b64(out)]+[part for m in mods for part in (m["type"],b64(m["original"]),b64(m["modified"]))]))
    changes.update(m["type"] for m in mods)
reference.cleaning_patterns=all_rules
for s in cases[3:7]:
    assert reference.clean_repetitions(s)==(s,[])
assert set(changes)=={n for n,_,_ in reference.cleaning_patterns}|{"generic_repetition_safety_net","length_limit_truncation"},changes
got=subprocess.run(sys.argv[3:],input="\n".join([f"|{b64(c)}" for c in cases]+[f"{m}|{b64(c)}" for m,c in isolated])+"\n",text=True,capture_output=True,check=True).stdout.splitlines()
assert len(got)==len(want),(len(got),len(want))
assert got==want,next((i for i,(a,b) in enumerate(zip(got,want)) if a!=b),None)
print(f"CLASSIC_FULL_REPETITION_PASS cases={len(cases)} isolated={len(isolated)} changes={dict(changes)}")
