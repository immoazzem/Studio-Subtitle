"""Verify reachable transport and generate a display-content differential, with offline upstream code only."""
import ast
import base64
import copy
import dataclasses
import logging
import random
import re
import runpy
import sys
from pathlib import Path
from types import ModuleType, SimpleNamespace
from typing import Any, Dict, List, Tuple
import pysrt
import regex
from binding_transport import get_reader
from repetition_fixture import DIALOGUE, LABELS, SHORT, STARTS, tokens

d = Path(sys.argv[1])
compare_lone_cues = sys.argv[2:] == ["--nonverbal"]
logger = logging.getLogger("qa")
def subset(name, keep):
    tree = ast.parse((d / name).read_bytes())
    tree.body = [x for x in tree.body if keep(x)]
    assert tree.body
    return tree

# The prepare scripts validate the exact source files first. Load the active cleaner methods;
# the unused editing tools and their optional ML dependencies are not needed.
const = {}
exec(compile((d/"sanitization_constants.py").read_bytes(), "pinned constants", "exec"), const)
tree = subset("repetition_cleaner.py",lambda x:getattr(x,"name",None)=="RepetitionCleaner")
tree.body[0].body = [x for x in tree.body[0].body if getattr(x,"name",None) in
                     ("__init__","clean_repetitions","_detect_generic_repetition")]
env = dict(regex=regex, logger=logger, RepetitionConstants=const["RepetitionConstants"],Tuple=Tuple,List=List,Dict=Dict)
exec(compile(tree,"pinned repetition_cleaner.py","exec"),env)
def assignment(n, name):
    return isinstance(n,ast.Assign) and any(getattr(k,"id",None)==name for k in n.targets)
noncut = subset("cleanup.py",lambda n:assignment(n,"NO_CUT"))
exec(compile(noncut,"pinned cleanup.py","exec"),env)
# Validate the specific configuration used by the three CrispASR rows rather than reusing Classic's 200.
factory = next(n for n in ast.parse((d/"cleanup.py").read_bytes()).body if getattr(n,"name",None)=="make_sanitizer")
assert any(isinstance(k, ast.keyword) and k.arg=="MAX_SUBTITLE_TEXT_LENGTH" and getattr(k.value,"id",None)=="NO_CUT"
           for k in ast.walk(factory))
repetition=env["RepetitionCleaner"](dataclasses.replace(const["RepetitionConstants"](),MAX_SUBTITLE_TEXT_LENGTH=env["NO_CUT"]))
ling = ModuleType("whisperjav.modules.subtitle_sanitizer"); ling.re = re
exec(compile(subset("subtitle_sanitizer.py",lambda n:assignment(n,"_HAS_LINGUISTIC_CONTENT")),
             "pinned subtitle_sanitizer.py","exec"),ling.__dict__)
sys.modules[ling.__name__]=ling
tree=subset("cleanup.py",lambda n:getattr(n,"name",None)=="SrtCleanup")
tree.body[0].body=[n for n in tree.body[0].body if getattr(n,"name",None) in ("_sanitize","_merge_duplicates","_mark_hallucination")]
env.update(copy=copy,Any=Any,Path=Path,DUPLICATES="duplicates",REPETITION="repetition",HALLUCINATION="hallucination")
exec(compile(tree,"pinned cleanup.py","exec"),env)
stage=env["SrtCleanup"]()
stage.stages=("duplicates","repetition"); stage.language="ja"
sanitizer=SimpleNamespace(constants={"cross_subtitle":const["CrossSubtitleConstants"]()},
    repetition_cleaner=repetition, _record_removal=lambda *args:None, _record_modification=lambda *args:None)
def reference(rows):
    path=d/"repetition-input.srt"
    pysrt.SubRipFile([pysrt.SubRipItem(index=i,start=pysrt.SubRipTime.from_ordinal(a),
        end=pysrt.SubRipTime.from_ordinal(b),text=t) for i,(a,b,t) in enumerate(rows,1)]).save(str(path),encoding="utf-8")
    stage._sanitize(sanitizer,path,{})
    return [(sub.start.ordinal,sub.end.ordinal,sub.text) for sub in pysrt.open(str(path),encoding="utf-8")]

# Read the six Android packets' same neutral bytes through the authentic native word builder,
# getters, Python binding, WhisperJAV UTF-8 adapter and timed-line rule before post-stitch cleanup.
read = get_reader(d)
sys.argv=["oracle.py",str(d)]
lines = runpy.run_path(str(Path(__file__).with_name("oracle.py")))
def spoken(label,start):
    raw = read(label,tokens(label))
    assert raw[0].words and all(t.has_timestamps for t in raw[0].tokens)
    assert len(raw[0].words)==1 and raw[0].words[0].text==label
    segs=lines["m"].segments_from_binding(raw)
    return [(round(a*1000),round(b*1000),t) for t,a,b in
        lines["rules"].tokens_rule(start/1000,(start+700)/1000,segs,cut_at_pauses=False)]
android=[row for t,start in zip(LABELS,STARTS) for row in spoken(t,start)]
assert android==[(s+50,s+600,t) for s,t in zip(STARTS,LABELS)],android
assert reference(android)==[(950,3700,SHORT),(4250,4800,SHORT),(5350,5900,SHORT),(6450,7000,DIALOGUE)]
print("Real C ABI getters + derived words + pinned Python binding: six well-timed staged groups; Android expected output", reference(android))

# The static file keeps a standalone host smoke test. Add deterministic cases only in this checkout.
resource=Path("app/src/test/resources/crisp-within-repetition.tsv")
fixed=[]
for line in resource.read_text().splitlines():
    if not line or line.startswith("#"): continue
    left,right=line.split("\t")
    decode=lambda v:base64.b64decode(v).decode()
    actual=reference([(0,500,decode(left))])
    assert [r[2] for r in actual]==([decode(right)] if right!="-" else [])
    fixed.append(decode(left))
strings=["あ゛あ゛あ゛あ゛です", "港、港、港、駅", "港、港、駅", "Port, Port, Port, Next", "Blue Blue Blue sky",
         "A"*40, "XY"*21, "abcdef"*9, "Route 2: 名古屋", DIALOGUE, "🌱", "!?!"*25,
         "ナナナナ東", "列車〜〜〜〜を待つ", "".join(chr(0x4e00+i) for i in range(230)),
         "".join(chr(0x4e00+i) for i in range(4097))]
rng=random.Random(412071)
for _ in range(64):
    word=rng.choice(["北口","Blue","ABC","７","サキ","港駅","🌱","Å","おい","犬🐾"])
    sep=rng.choice(["、",", "," ","","〜","\n","・","…"])
    body=(word+sep)*rng.choice([1,2,3,4,7,11])+rng.choice(["西口","","次"," 名古屋"," Route"])
    # The timed-line stage strips the two edges before writing these as stitched SRT cues.
    strings.append(body.strip())
changed=dropped=0
with resource.open("a",encoding="utf-8") as out:
    enc=lambda x:base64.b64encode(x.encode()).decode()
    for label in strings:
        rows=reference([(100,500,label)])
        result=rows[0][2] if rows else None
        assert len(rows)<=1
        if rows: assert rows[0][:2]==(100,500)
        dropped+=result is None
        changed+=result is not None and result!=label
        out.write(enc(label)+"\t"+("-" if result is None else enc(result))+"\n")
expected=f"Compared {len(fixed)+len(strings)} within-cue sequences across three ordinary recipes and three excluded recipes."
(d/"repetition-count.txt").write_text(expected)
print(f"Pinned reference: {len(fixed)} fixed + {len(strings)} held out; held-out {changed} rewritten, {dropped} removed; 230 and 4097 distinct characters retained.")

if compare_lone_cues:
    from nonverbal_oracle import compare
    compare(d, read, lines, stage, sanitizer, reference)
