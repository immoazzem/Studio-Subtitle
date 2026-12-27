"""Independent reference for the exact lone-cue stage; never opened by the Android app."""
import ast
import base64
import dataclasses
import json
import logging
import sys
from pathlib import Path
from types import ModuleType
from typing import Any, Dict, Optional
import pysrt
from nonverbal_fixture import MIXED, ONLY, STARTS, tokens

def module(name):
    if name not in sys.modules:
        m = sys.modules[name] = ModuleType(name)
        m.__path__ = []
    m = sys.modules[name]
    if "." in name:
        parent, child = name.rsplit(".", 1)
        setattr(module(parent), child, m)
    return m

def pinned(d, name, source, omit_requests=False):
    m = module(name)
    tree = ast.parse((d / source).read_bytes())
    if omit_requests:
        # The only adaptation outside I/O: don't import an unused HTTP client.
        assert sum(isinstance(n, ast.Import) and [a.name for a in n.names] == ["requests"] for n in tree.body) == 1
        tree.body = [n for n in tree.body if not (isinstance(n, ast.Import) and n.names[0].name == "requests")]
    exec(compile(tree, "pinned " + source, "exec"), m.__dict__)
    return m

def subs(path):
    return [(s.start.ordinal, s.end.ordinal, s.text) for s in pysrt.open(str(path), encoding="utf-8")]

def write(path, rows):
    pysrt.SubRipFile([pysrt.SubRipItem(index=i, start=pysrt.SubRipTime.from_ordinal(a),
        end=pysrt.SubRipTime.from_ordinal(b), text=t) for i, (a, b, t) in enumerate(rows,1)]
        ).save(str(path),encoding="utf-8")

def compare(d, read, lines, previous_stage, sanitizer, previous_reference):
    module("whisperjav.utils.logger").logger = logging.getLogger("reference")
    const = pinned(d, "whisperjav.config.sanitization_constants", "sanitization_constants.py")
    gate = pinned(d, "whisperjav.modules.subs_sanitization_gate", "subs_sanitization_gate.py")
    assert gate.DEFAULT == "strict" and not gate.relaxed()
    prefix = "whisperjav.modules.subtitle_pipeline.cleaners."
    nonling = pinned(d,prefix+"nonlinguistic_utterance_filter","nonlinguistic_utterance_filter.py")
    nonverbal = pinned(d,prefix+"nonverbal_line_filter","nonverbal_line_filter.py")
    pinned(d,prefix+"scene_overlap_resolver","scene_overlap_resolver.py")
    hallucination = pinned(d,"whisperjav.modules.hallucination_remover","hallucination_remover.py",omit_requests=True)
    cleanup = pinned(d,"whisperjav.crispasr.cleanup","cleanup.py")
    assert cleanup.SRT_STAGES == ("duplicates","hallucination","repetition","nonverbal","nonlinguistic","scene_overlap")

    # The original in-place filter, its order, gate and linguistic/repetition/regex rules execute.
    # Supply only the two versioned bundled JSON inputs, never a mutable remote cache or gist.
    class Bundled(hallucination.HallucinationRemover):
        def _load_json_from_url(self, url):
            name = {self.constants.FILTER_LIST_URL:"filter_list_v08.json",
                    self.constants.EXACT_LIST_URL:"regexp_v09.json"}[url]
            return json.loads((d / name).read_bytes())
    h = Bundled(const.HallucinationConstants(), "ja")
    assert len(h._exact_lists["japanese"]) > 3000 and len(h._regex_patterns) > 10

    # The unrelated artifact report sink isn't under comparison. Use the genuine two record types
    # for SrtCleanup.run; its full six stages and byte-identical stitched-original copy run normally.
    ss = module("whisperjav.modules.subtitle_sanitizer")
    record_types = ast.parse((d/"subtitle_sanitizer.py").read_bytes())
    record_types.body = [n for n in record_types.body if getattr(n,"name",None) in ("ArtifactEntry","Phase1Stats")]
    assert len(record_types.body) == 2
    ss.__dict__.update(dataclass=dataclasses.dataclass, Optional=Optional, Dict=Dict, Any=Any)
    exec(compile(record_types,"pinned sanitizer record types","exec"), ss.__dict__)
    sanitizer.hallucination_remover = h
    sanitizer.artifact_entries = []
    sanitizer._save_artifacts_srt = lambda *args: None
    ordinary = cleanup.SrtCleanup(cleanup.SRT_STAGES, "ja")
    ordinary._sanitizer = sanitizer
    expected = [(3150,3510,"切符。"),(4250,4690,"はいはい。"),(5350,5900,"はい、佐藤さん"),(6450,7000,"すみません、佐藤さん")]
    for name, labels, want, drops in (("mixed", MIXED, expected, 2), ("only", ONLY, [], 6)):
        rows = []
        for start,label in zip(STARTS,labels):
            bound = read(label, tokens(label))
            assert bound[0].words and all(t.has_timestamps for t in bound[0].tokens)
            assert h.remove_hallucinations(label, "ja") == (label, []), label
            js = lines["m"].segments_from_binding(bound)
            rows += [(round(a*1000),round(b*1000),text) for text,a,b in
                     lines["rules"].tokens_rule(start/1000,(start+700)/1000,js,cut_at_pauses=False)]
        assert [r[2] for r in rows] == labels, rows
        # Distinguish a real nonverbal drop from a row already deleted by a preceding stage.
        previous_stage.stages = ("duplicates","hallucination","repetition")
        before = previous_reference(rows)
        assert [r[2] for r in before] == ["切、" if t=="切、切、切、" else t for t in labels], before
        path = d / (name+".srt")
        write(path,rows)
        original=path.read_bytes()
        stats, count=ordinary.run(path, d/"trace",name,len(rows))
        assert (d/"trace"/(name+".original.srt")).read_bytes() == original
        assert stats["nonverbal_dropped"] == drops and not stats["hallucinations_removed"], stats
        assert stats.get("nonlinguistic_dropped",0) == stats.get("overlap_nested_dropped",0) == stats.get("overlap_shifted",0) == 0
        assert count == len(want) and subs(path) == want, (name,subs(path),stats)
        print("Full pinned bundled strict reference", name, ": 6 valid binding groups;", drops, "nonverbal drops;", count, "final cues", want)

    # Generate single-stage decisions from the actual file reader/filter, not Android or the prior Chronos port.
    # These are SRT-stage stress inputs, not claims that a recognizer emitted each string.
    resource=Path("app/src/test/resources/crisp-lone-cues.tsv")
    data=[]
    for line in resource.read_text().splitlines():
        if line and not line.startswith("#"):
            verdict, encoded=line.split("\t")
            data.append((base64.b64decode(encoded).decode(),verdict))
    fixed=len(data)
    labels=[]
    for token in nonverbal.NONVERBAL_TOKENS:
        labels.extend([token, token+"。", "「"+token+"？」", token*2, token+"です。",
                       token+"駅", "駅"+token, token+"\n駅", "駅\n"+token])
    for mark in sorted(nonling.PUNCTUATION_CHARS):
        labels.extend(["ふ"+mark+"っ", "ふ"+mark+"っです", "駅"+mark+"切"])
    labels.extend(["は\nい", "ふ\nっ", "ふ\tっ", "ふ\u0085っ", "ふ\u00a0っ", "ふ\u200bっ",
                   "ふ～っ", "ふーっ", "切符切れ。", "切さん", "切。駅", "いいえ。", "はい、はい。",
                   "すみません", "佐藤さん", "ごめんなさい", "うん、また明日。", "A切", "হ্যাঁ", "ううん", "!?…", "♡♪"])
    labels=list(dict.fromkeys(labels))
    data.extend((label,None) for label in labels)
    path=d/"lone-matrix.srt"
    rows=[(1000*i+50,1000*i+600,t) for i,(t,_) in enumerate(data,1)]
    write(path,rows)
    original=subs(path)
    # SRT readers may normalize an exotic embedded Unicode line separator; compare the
    # real parsed cue fed to this stage, not the unparsed test input.
    assert [(a,b) for a,b,_ in original] == [(a,b) for a,b,_ in rows]
    assert original[:fixed] == rows[:fixed]
    stats=nonverbal.NonverbalLineFilter().filter_srt_file(path)
    kept={a:(b,t) for a,b,t in subs(path)}
    assert len(kept)==stats["final_count"]
    dropped=0
    with resource.open("a",encoding="utf-8") as out:
        for i,((a,b,t),(_,old)) in enumerate(zip(original,data)):
            removed=a not in kept
            if not removed: assert kept[a]==(b,t)
            verdict="drop" if removed else "keep"
            dropped+=removed
            if i<fixed:
                assert old==verdict,(t,old,verdict)
            else:
                out.write(verdict+"\t"+base64.b64encode(t.encode()).decode()+"\n")
    message=f"Compared {len(data)} exact nonverbal cues ({dropped} dropped) for 3 ordinary and 3 excluded recipes."
    (d/"nonverbal-count.txt").write_text(message)
    print("Pinned whole-line filter:", fixed, "fixed;", len(labels), "generated;", stats)
