"""Check neutral public test vectors with the two exact WhisperJAV v1.10.4 sources, not a rewritten oracle.
Also produce an input-only JNI byte table for the first three Android speech groups.
Usage: python3 .../oracle.py DIRECTORY_WITH_lines.py_AND_engine.py [OUTPUT_HEADER]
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
if len(sys.argv) == 3:
    Path(sys.argv[2]).write_text("\n".join(headers)+"\n")
