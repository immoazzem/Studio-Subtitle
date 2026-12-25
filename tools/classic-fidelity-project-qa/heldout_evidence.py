"""Exact Android->pinned ARM reference comparison for one licensed held-out fixture.

Reference input is selected.tsv emitted by the unchanged ARM Python oracle. Android
input is the diagnostic written by the actual debug project job; neither reads the
other. Only numeric aggregates, ordered section fingerprints and confidence values
cross runner boundaries. No audio, transcript, model or reference file is uploaded.
"""
import argparse
import base64
import hashlib
import json
import math
import os
from pathlib import Path

CASE = "neutral-heldout-94s"
KEYS = ("scenes", "groups", "segments", "tokens", "words", "cues")
TOL = 1e-4  # unchanged from FidelitySelectedGroupsCli; never applied to a clock or ID

def require(ok, problem):
    if not ok:
        raise ValueError(problem)

def clock(x):
    x = float(x)
    require(math.isfinite(x), "non-finite clock")
    return (x or 0.0).hex()  # exact binary64; +0 and -0 have the same timing

def probability(x):
    x = float(x)
    require(math.isfinite(x), "non-finite score")
    return x

def decode(x):
    return "" if x == "-" else base64.b64decode(x, validate=True).decode("utf-8")

def blank():
    return {k: [] for k in (*KEYS, "lp", "p")} | {"rejections": [0, 0]}

def append_word(d, scene, group, seg, text, a, b, p, origin, group_origin):
    # Preserve exact group-local boundaries AND their unrounded source clock.
    absolute_a = (float(origin)+float(group_origin))+float(a)
    absolute_b = (float(origin)+float(group_origin))+float(b)
    d["words"].append([scene, group, seg, text, clock(a), clock(b), clock(absolute_a), clock(absolute_b)])
    d["p"].append(probability(p))

def reference(tsv):
    d = blank()
    active = False
    seen = ended = 0
    for line in tsv.splitlines():
        tag, *v = line.split("\t")
        if tag == "CASE":
            active = v == [CASE]
            seen += int(active)
        elif active:
            if tag == "END":
                active = False
                ended += 1
            elif tag == "SCENE":
                si, off, end, first, last = v
                scene = int(si)
                group = -1
                d["scenes"].append([scene, clock(off), clock(end), int(first), int(last)])
            elif tag == "GROUP":
                group += 1
                gstart, gend = v[:2]
                d["groups"].append([scene, group, clock(off), clock(gstart), clock(gend)])
            elif tag == "RAW":
                sid, seek, start, end, lp, text, ids, nw = v
                seg = int(sid)
                d["segments"].append([scene, group, seg, int(seek), clock(start), clock(end), decode(text), int(nw)])
                d["tokens"].append([scene, group, seg, [] if ids == "-" else list(map(int,ids.split(",")))])
                d["lp"].append(probability(lp))
            elif tag == "WORD":
                a, b, p, word = v
                append_word(d,scene,group,seg,decode(word),a,b,p,off,gstart)
            elif tag == "CUE":
                a, b, text = v
                d["cues"].append([int(a),int(b),decode(text)])
            elif tag == "FILTERS":
                lp, nv = map(int,v)
                d["rejections"][0] += lp
                d["rejections"][1] += nv
            else:
                require(tag in ("ENDGROUP", "KEEP"), "unexpected pinned reference row type")
    require(seen == ended == 1, "missing, duplicated, or incomplete pinned case")
    return d

def project(doc):
    require(doc["format"] == 1 and doc["engine"] == "fidelity-tiny-aggressive" and doc["export"] is False,
            "not a non-exporting real Fidelity Tiny diagnostic")
    require(doc["sourceSamples"] == 1512000, "unexpected source length")
    d=blank()
    spans=doc["sceneSpans"]
    require(len(spans)==doc["scenes"], "scene span count")
    for i,s in enumerate(spans):
        d["scenes"].append([i,clock(s["start"]),clock(s["end"]),s["firstSample"],s["lastSample"]])
    local={}
    for g in doc["rawGroups"]:
        scene=g["scene"]; group=local.get(scene,0); local[scene]=group+1
        off=g["sceneAsrOffset"]; start=g["groupOffset"]
        require(clock(off)==d["scenes"][scene][1], "group scene origin is inconsistent")
        d["groups"].append([scene,group,clock(off),clock(start),clock(g["groupEnd"])])
        for s in g["segments"]:
            seg=s["id"]
            d["segments"].append([scene,group,seg,s["seek"],clock(s["groupStart"]),clock(s["groupEnd"]),s["text"],len(s["words"])])
            d["tokens"].append([scene,group,seg,s["tokens"]])
            d["lp"].append(probability(s["avgLogprob"]))
            for w in s["words"]:
                append_word(d,scene,group,seg,w["text"],w["start"],w["end"],w["probability"],off,start)
    for c in doc["cues"]:
        d["cues"].append([c["startMs"],c["endMs"],c["text"]])
    d["rejections"]=[doc["logprobRejected"],doc["nonverbalRejected"]]
    return d

def checksum(x):
    s=json.dumps(x, ensure_ascii=False, separators=(",",":"), allow_nan=False)
    return hashlib.sha256(s.encode("utf-8")).hexdigest()

def project_summary(d):
    # Whole ordered section digests; per-group section digests identify a failing group without
    # leaking any word, caption, token sequence or confidence in the logs.
    sections={k:checksum(d[k]) for k in KEYS}
    groups=[row[:2] for row in d["groups"]]
    localized={k:[checksum([row for row in d[k] if row[:2]==g]) for g in groups]
               for k in ("segments","tokens","words")}
    return {"sections":sections,"perGroup":localized,"confidence":{k:d[k] for k in ("lp","p")},
            "counts":[len(d["scenes"]),len(groups),len(d["segments"]),sum(len(r[3]) for r in d["tokens"]),len(d["words"]),len(d["cues"])],
            "rejections":d["rejections"],"lastMs":d["cues"][-1][1] if d["cues"] else None}

def compare(r,a,pinned=True):
    if pinned:
        require(r["counts"]==[2,19,22,403,314,19] and r["rejections"]==[3,0] and r["lastMs"]==89814,
                "pinned ARM reference no longer matches the prior held-out proof")
    problems=[]
    for k in ("counts","rejections","lastMs"):
        if r[k]!=a[k]:problems.append(f"{k}: expected {r[k]}, actual {a[k]}")
    for k in KEYS:
        if r["sections"][k]!=a["sections"][k]:
            mismatches=[i for i,(x,y) in enumerate(zip(r["perGroup"].get(k,[]),a["perGroup"].get(k,[]))) if x!=y]
            problems.append(f"{k}: exact ordered values differ"+(f" (group indices {mismatches})" if mismatches else ""))
    gaps=[]
    for k in ("lp","p"):
        x,y=r["confidence"][k],a["confidence"][k]
        if len(x)!=len(y):problems.append(f"{k}: confidence vector length differs");continue
        diff=max([abs(probability(i)-probability(j)) for i,j in zip(x,y)]+[0.])
        gaps.append(diff)
        if diff>TOL:problems.append(f"{k}: max delta {diff:.8g} exceeds unchanged {TOL}")
    require(not problems,"; ".join(problems))
    return gaps

def main():
    p=argparse.ArgumentParser()
    p.add_argument("side",choices=("reference","android","compare"))
    p.add_argument("file",nargs="?",type=Path)
    a=p.parse_args()
    if a.side=="compare":
        r=json.loads(os.environ["ARM_REFERENCE"]);android=json.loads(os.environ["ANDROID_RESULT"])
        gaps=compare(r,android)
        print("EXACT_ANDROID_HELDOUT: 94.500s / 2 scenes / 19 groups / 22 segments / 403 committed IDs / "
              "314 word texts and exact group/original clocks / 19 ordered cues with exact text and file ms; "
              f"last 89814 ms, 3 low-confidence rejections, max logprob delta {gaps[0]:.8g}, "
              f"max word confidence delta {gaps[1]:.8g}; no export")
    else:
        data=a.file.read_text(encoding="utf-8")
        d=reference(data) if a.side=="reference" else project(json.loads(data))
        summary=project_summary(d)
        public=json.dumps(summary,allow_nan=False,separators=(",",":"))
        require(len(public)<65000,"unexpected GitHub job output size")
        with open(os.environ["GITHUB_OUTPUT"],"a",encoding="utf-8") as f:f.write("summary="+public+"\n")
        print(a.side, "counts (scenes, groups, segments, committed IDs, words, cues):",summary["counts"],
              "last original-clock ms:",summary["lastMs"],"no model/audio/transcript artifact")
if __name__=="__main__":
    main()
