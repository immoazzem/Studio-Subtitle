"""Decision probe only. Execute the unmodified six-stage SRT orchestrator with v1.10.4's bundled files."""
import json
import logging
from pathlib import Path
import sys
from types import ModuleType
import pysrt

root = Path(sys.argv[1]).resolve()
sys.path.insert(0, str(root))
# These imports are for unused paths. No HTTP implementation, ML processing, user cache or installer.
for name in ("requests", "numpy"):
    sys.modules[name] = ModuleType(name)
log = ModuleType("whisperjav.utils.logger")
log.logger = logging.getLogger("offline-reference")
sys.modules[log.__name__] = log

def offline(event, args):
    if event.startswith("socket."):
        raise RuntimeError("Reference network access is disabled")

sys.addaudithook(offline)

from whisperjav.modules import subs_sanitization_gate as gate
from whisperjav.modules.hallucination_remover import HallucinationRemover
from whisperjav.crispasr import cleanup

assert gate.DEFAULT == "strict" and not gate.relaxed()
stages = ("duplicates", "hallucination", "repetition", "nonverbal", "nonlinguistic", "scene_overlap")
assert cleanup.SRT_STAGES == stages

def bundled(self, url):
    # Replace only acquisition, before constructing the normal processors; every decision and trace writer are upstream.
    name = {self.constants.FILTER_LIST_URL: "filter_list_v08.json", self.constants.EXACT_LIST_URL: "regexp_v09.json"}[url]
    return json.loads((root / "whisperjav/data/hallucination_filters" / name).read_bytes())

HallucinationRemover._load_json_from_url = bundled

def actual_rows(path):
    return [(s.start.ordinal, s.end.ordinal, s.text) for s in pysrt.open(str(path), encoding="utf-8")]

def compare(label, rows, decisions):
    # Each field describes the expected exact text and the remover's reason on these neutral test captions.
    assert len(rows) == len(decisions)
    for include in (False, True):
        folder = root / "observations" / label / ("strict" if include else "without-list-stage")
        folder.mkdir(parents=True, exist_ok=False)
        path = folder / "input.srt"
        trace = folder / "trace"
        pysrt.SubRipFile([pysrt.SubRipItem(index=i,
            start=pysrt.SubRipTime.from_ordinal(a), end=pysrt.SubRipTime.from_ordinal(b), text=t)
            for i, (a,b,t) in enumerate(rows,1)]).save(str(path), encoding="utf-8")
        original = path.read_bytes()
        selected = stages if include else tuple(s for s in stages if s != "hallucination")
        run = cleanup.SrtCleanup(selected, language="ja")
        if include:
            h = run._get_sanitizer().hallucination_remover
            assert (len(h._exact_lists["japanese"]), len(h._regex_patterns)) == (3351,36)
            for (_, _, t), (expected, reason) in zip(rows, decisions):
                got, mods = h.remove_hallucinations(t, "ja")
                assert (got, [m["type"] for m in mods]) == (expected or "", [reason] if reason else []), (t,got,mods)
        stats, count = run.run(path, trace, label, len(rows))
        expected = [(a,b,target) for (a,b,_), (target,_) in zip(rows, decisions) if target is not None] if include else rows
        assert count == len(expected) and actual_rows(path) == expected, (label, include, actual_rows(path), expected, stats)
        assert (trace / (label + ".original.srt")).read_bytes() == original
        entries = run._get_sanitizer().artifact_entries
        want_changes = [(t, value) for (_,_,t), (value,_) in zip(rows,decisions) if t != value] if include else []
        assert [(e.original_text, e.modified_text) for e in entries] == want_changes
        artifacts = trace / (label + ".artifacts.srt")
        assert artifacts.exists() == bool(want_changes)
        if want_changes:
            written = [t for _,_,t in actual_rows(artifacts)]
            assert len(written) == len(want_changes)+1, written
            for text, (t,change) in zip(written[1:], want_changes):
                assert ("Original: "+t) in text and (change is None or "Modified: "+change in text), text
        print(label, "strict" if include else "without hallucination stage", "saved", len(rows), "->", count,
              "; original copy exact; trace entries:", len(entries))
    for (_,_,t),(target,reason) in zip(rows,decisions):
        print(f"  {t!r} -> {target!r} ({reason or 'unchanged'})")

# Observed saved Android display track, not freshly decoded or re-inferred here:
# 52117189499 / 161153429835, ordinary Home > Transcribe saved audio, timed staged recognition records.
geometry = [(1000,1120,"「風。」"),(1280,1420,"『雨？』"),(3000,3150,"朝。\n昼！"),
            (3220,3370,"夕"),(4910,5570,"値3.5．次")]
compare("saved-android-geometry",geometry,[(None,"bracketed_context"),(None,"bracketed_context"),
    ("朝。\n昼！",None),("夕",None),("値3.5．次",None)])

# Additional authored SRT-stage controls. They are not claimed to have been heard by a trained model.
cases = [
    ("お母さん。",None,"exact_match_punct_normalized"),
    ("お母さん、お水をどうぞ。","お母さん、お水をどうぞ。",None),
    ("笑顔で撮ろう。","顔で撮ろう。","regex_partial_strip"),
    ("すみません、佐藤さん","すみません、佐藤さん",None),
    ("I'm sorry.",None,"exact_match_full_normalized"),
    ("風。","風。",None), ("雨？","雨？",None),
    ("ご視聴ありがとうございました。",None,"exact_match_full_line"),
]
compare("dialogue-and-controls",[(i*1000+100,i*1000+800,t) for i,(t,_,_) in enumerate(cases)],
        [(target,reason) for _,target,reason in cases])
print("Decision probe passed; no Android product edit, inference, package or external artifacts.")
