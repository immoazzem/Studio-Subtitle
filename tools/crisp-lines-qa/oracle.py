"""Check neutral public test vectors with the two exact WhisperJAV v1.10.4 sources, not a rewritten oracle.
Also produce an input-only JNI byte table for the first three Android speech groups.
Usage: python3 .../oracle.py DIRECTORY_WITH_lines.py_AND_engine.py [OUTPUT_HEADER] [--append-heldout]
The optional last argument appends deterministic reference outputs only to the disposable host test resource.
"""
import ast
import codecs
from dataclasses import dataclass
from hashlib import sha256
from pathlib import Path
import struct
import sys
from types import ModuleType, SimpleNamespace
from typing import List, Optional, Sequence, Tuple

root = Path(sys.argv[1])
def source(name, digest):
    raw = (root / name).read_bytes()
    assert sha256(raw).hexdigest() == digest, name
    return raw.decode()

engine = source("engine.py", "c49d13c94248ee793d7749cf86e168d72b1f844b6e42935ff422534352b5c481")
lines = source("lines.py", "3574b354f73f61db5115a030b291aaca26ff7efd3c20e44684797d96eabe64af")
# Load the real lightweight types/byte adapter without installing unrelated ML, logging or ASR packages.
names = {"CrispToken", "CrispWord", "CrispSegment", "_confidence", "tokens_from_binding", "segments_from_binding"}
subset = ast.parse(engine)
subset.body = [n for n in subset.body if getattr(n, "name", None) in names]
assert {n.name for n in subset.body} == names
m = ModuleType("whisperjav.crispasr.engine")
m.__dict__.update({n: globals()[n] for n in ("dataclass", "Optional", "Sequence", "Tuple", "List", "codecs")})
sys.modules[m.__name__] = m
exec(compile(subset, "pinned engine.py", "exec"), m.__dict__)
rules = ModuleType("pinned_lines")
sys.modules[rules.__name__] = rules
exec(compile(lines, "pinned lines.py", "exec"), rules.__dict__)

def text(s):
    return s.replace("\\n", "\n")
def record(a, b, body):
    return struct.pack("<qqi", a, b, len(body)) + body

cases = []
for row in Path("app/src/test/resources/crisp-spoken-lines.tsv").read_text().splitlines():
    if not row or row.startswith("#"):
        continue
    kind, a, b, data = row.split("\t", 3)
    if kind == "C":
        cases.append((a, int(b), int(data), [], []))
    elif kind == "E":
        cases[-1][4].append((text(data), int(a), int(b)))
    elif kind == "S":
        cases[-1][3].append((int(a), int(b), text(data), []))
    elif kind in ("T", "B"):
        cases[-1][3][-1][3].append((int(a), int(b), bytes.fromhex(data) if kind == "B" else text(data).encode()))
    else:
        raise ValueError(kind)
headers = []
total = 0
for i, (name, start, end, segments, expected) in enumerate(cases):
    packet = struct.pack("<i", len(segments))
    binding = []
    for a, b, label, tokens in segments:
        packet += record(a, b, label.encode()) + struct.pack("<i", len(tokens))
        mapped = []
        for s, t, body in tokens:
            packet += record(s, t, body)
            mapped.append(SimpleNamespace(start=None if s < 0 else s / 100, end=None if t < 0 else t / 100,
                confidence=-1.0, text=body.decode(errors="replace"), raw_text=body))
        binding.append(SimpleNamespace(start=a/100, end=b/100, text=label, tokens=mapped, words=()))
    output = rules.tokens_rule(start/1000, end/1000, m.segments_from_binding(binding), cut_at_pauses=False)
    result = [(label, round(a * 1000), round(b * 1000)) for label, a, b in output]
    assert result == expected, (name, result, expected)
    total += len(result)
    if i < 3:
        headers.append(f"static const unsigned char packet{i+1}[]={{" + ",".join(map(str, packet)) + "};")
print(f"Independent pinned Python oracle: {len(cases)} groups; {total} expected cues; first three JNI input packets contain no expected output.")
if len(sys.argv) >= 3:
    Path(sys.argv[2]).write_text("\n".join(headers)+"\n")

if len(sys.argv) == 4:
    assert sys.argv[3] == "--append-heldout"
    import random
    r = random.Random(1840317)
    # Held out of the production code and the Android JNI table; build packet inputs from text,
    # not from the Android output. Exercise all-collapsed, backtracking, missing, or long token times;
    # multiple segments, split UTF-8, internal marks, emoji, decimal points, orphan marks and quotes.
    rows = ["# Disposable deterministic held-out differential"]
    ncues = 0
    for case_id in range(128):
        start = r.randrange(300000)
        duration = r.randrange(500, 2800)
        end = start + duration
        top = duration // 10
        rows.append(f"C\theld-{case_id}\t{start}\t{end}")
        binding = []
        for _ in range(r.randint(1, 3)):
            fragments = [r.choice(("青", "空", "駅", "A", "🌱", "音。色", "3.5", "．", ".", "、", "！", "…", "。", "『", "』", "（", "）", "・", "'"))
                         for _ in range(r.randint(2, 11))]
            labels = [r.choice(("", "", "", " ", "　")) + word for word in fragments]
            label = "".join(labels)
            rows.append(f"S\t0\t{top}\t{label}")
            mapped = []
            t = r.randrange(max(1,top//2))
            for token in labels:
                t = min(top + 30, max(0, t + r.randrange(-11, 25)))
                e = max(0,t + r.randrange(-4,20))
                raw = token.encode()
                if len(raw) > 1 and r.randrange(4) == 0:
                    cut = r.randrange(1,len(raw))
                    units = [(t,t,raw[:cut]),(t,e,raw[cut:])]
                else:
                    units = [(t,e,raw)]
                for s,b,body in units:
                    if case_id % 17 == 0 and r.randrange(4) == 0:
                        s = -1
                    rows.append(f"B\t{s}\t{b}\t{body.hex()}")
                    mapped.append(SimpleNamespace(start=None if s<0 else s/100, end=b/100,
                        confidence=-1.0,text=body.decode(errors="replace"),raw_text=body))
            binding.append(SimpleNamespace(start=0.0,end=top/100,text=label,tokens=mapped,words=()))
        result = rules.tokens_rule(start/1000,end/1000,m.segments_from_binding(binding),cut_at_pauses=False)
        for label,s,t in result:
            label = label.replace("\n","\\n")
            rows.append(f"E\t{round(s*1000)}\t{round(t*1000)}\t{label}")
        ncues += len(result)
    test_resource = Path("app/src/test/resources/crisp-spoken-lines.tsv")
    with test_resource.open("a") as fp:
        fp.write("\n".join(rows)+"\n")
    print(f"Held-out Python differential: 128 groups, {ncues} expected display cues, seed 1840317.")
