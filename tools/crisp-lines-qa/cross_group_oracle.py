"""Execute the first post-stitch stage in pinned WhisperJAV; emit only native INPUT for the 6-group journey.
Usage: python cross_group_oracle.py DIR {host,android}; prepare-cross-group.sh supplies verified source and pysrt.
"""
import ast
import base64
import hashlib
import random
import runpy
import struct
import sys
from pathlib import Path
from types import SimpleNamespace
from typing import Any, Dict, List
import pysrt

root, target = Path(sys.argv[1]), sys.argv[2]
assert target in ("host", "android")
def source(name, digest):
    data = (root / name).read_bytes()
    assert hashlib.sha256(data).hexdigest() == digest, name
    return data

# Import no ML stack, execute no other sanitizer/filter, consult no remote dictionaries.
constants = {}
exec(compile(source("sanitization_constants.py","34737f397fcfcc299e34b58a01ba2a22d90b7ca8078307809469aca5a004a375"),
             "pinned sanitization_constants.py","exec"),constants)
tree = ast.parse(source("cleanup.py","8b3b6fdfe701276a9080b7a5795387a9baf852a3e4fe1a2a975d0d7f60213b34"))
[kind] = [n for n in tree.body if isinstance(n,ast.ClassDef) and n.name=="SrtCleanup"]
[method] = [n for n in kind.body if isinstance(n,ast.FunctionDef) and n.name=="_merge_duplicates"]
kind.body, tree.body = [method], [kind]
ns = {"List":List,"Dict":Dict,"Any":Any}
exec(compile(tree,"pinned cleanup.py","exec"),ns)
def reference(rows):
    subs = [pysrt.SubRipItem(index=i,start=pysrt.SubRipTime.from_ordinal(s),end=pysrt.SubRipTime.from_ordinal(e),text=t)
            for i,(s,e,t) in enumerate(rows,1)]
    trace, stats = [], {}
    recorder = SimpleNamespace(constants={"cross_subtitle":constants["CrossSubtitleConstants"]()},
                               _record_modification=lambda *args: trace.append(args))
    out = ns["SrtCleanup"]._merge_duplicates(recorder,subs,stats)
    assert stats["duplicates_merged"]==len(trace)
    return [(v.start.ordinal,v.end.ordinal,v.text) for v in out]

# Independently check the 6-group Android fixture through the existing hash-verified upstream
# engine adapter and tokens_rule before applying the pinned duplicate method, in that order.
old_args = sys.argv[:]
sys.argv = [str(Path(__file__).with_name("oracle.py")),str(root)]
original = runpy.run_path(sys.argv[0])
sys.argv = old_args
m, rules, record = (original[k] for k in ("m","rules","record"))
segments = []
headers = []
a,b = "駅に着いた。","次は港です。"
for i, start in enumerate((900,2000,3100,4200,5300,6400)):
    sentence = a if i < 3 else b
    tokens = [(10 if i == 5 else 5,60,sentence[:-1]),(60,65,"。")]
    data = struct.pack("<i",1)+record(0,68,sentence.encode())+struct.pack("<i",len(tokens))
    binding = []
    for s,e,t in tokens:
        data += record(s,e,t.encode())
        binding.append(SimpleNamespace(text=t,raw_text=t.encode(),start=s/100,end=e/100,confidence=-1.0))
    seg = m.segments_from_binding([SimpleNamespace(start=0,end=.68,text=sentence,tokens=binding,words=())])
    joined = rules.tokens_rule(start/1000,(start+700)/1000,seg,cut_at_pauses=False)
    segments += [(round(s*1000),round(e*1000),t) for t,s,e in joined]
    headers.append(f"static const unsigned char packet{i+1}[]={{"+",".join(map(str,data))+"};")
assert reference(segments)==[(950,3700,a),(4250,4800,b),(5350,5900,b),(6500,7000,b)]
print("Pinned six-group journey: 6 original segments -> 6 spoken cues -> 4 display cues:",reference(segments))
if target=="android":
    (root.parent/"crisp_packets.h").write_text("\n".join(headers)+"\n")

samples = Path("app/src/test/resources/crisp-duplicate-runs.tsv")
fixed = []
for line in samples.read_text().splitlines():
    if not line or line.startswith("#"): continue
    cells = line.split("\t")
    if cells[0]=="C":
        fixed.append((cells[1],[],[]))
    else:
        assert len(cells)==4 and cells[0] in ("I","E")
        fixed[-1][1 if cells[0]=="I" else 2].append((int(cells[1]),int(cells[2]),base64.b64decode(cells[3]).decode()))
assert fixed[0][1]==segments
for name,rows,expected in fixed:
    assert reference(rows)==expected,(name,reference(rows),expected)
if target=="host":
    # Seeded fixture generation only creates model-like input, no Kotlin implementation knowledge.
    rng = random.Random(3107191)
    counts = [len(fixed),sum(len(r) for _,r,_ in fixed),sum(len(e) for _,_,e in fixed)]
    with samples.open("a",encoding="utf-8") as out:
        for i in range(96):
            rows = []
            end = rng.randrange(200,4000)
            for _ in range(rng.randrange(1,9)):
                label = rng.choice([a,b,"  Blue sky.","Blue  sky.","青い\n空。", "駅です？", "é", "e\u0301"])
                for _ in range(rng.randrange(1,7)):
                    start = end + rng.choice([-17,-1,0,37,410,598,599,600,601,901])
                    end = start+rng.randrange(45,400)
                    text = rng.choice(["","\u0085","　"," "])+label+rng.choice([""," ","\u3000"])
                    rows.append((start,end,text))
            expected = reference(rows)
            counts[0]+=1; counts[1]+=len(rows); counts[2]+=len(expected)
            out.write(f"C\theld-{i}\n")
            for tag, data in (("I",rows),("E",expected)):
                for start,end,text in data:
                    out.write(f"{tag}\t{start}\t{end}\t{base64.b64encode(text.encode()).decode()}\n")
    # Kotlin's comparison count must match this independent total; a missing/skipped suite cannot go green.
    summary=f"Compared pinned duplicate runs: {counts[0]} sequences / {counts[1]} input cues / {counts[2]} output cues."
    print(summary)
    (root/"duplicate-count.txt").write_text(summary)
