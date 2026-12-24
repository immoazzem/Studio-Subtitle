"""Score real exported SRT against four independently published, timed utterance labels.
Deterministic substring anchors are predeclared per sentence; CER includes insertions.
The recognizer never receives these labels or expected text. This is utterance-level,
NOT reference word alignment, general Japanese accuracy, speaker identity or device QA.
"""
import json, os, re, sys, unicodedata
from pathlib import Path

def normalize(s):
    return "".join(c for c in unicodedata.normalize("NFKC",s).lower() if c.isalnum())

def cer(ref,hyp):
    a,b=normalize(ref),normalize(hyp)
    if not a: raise ValueError("Empty reference")
    prev=list(range(len(b)+1))
    for i,c in enumerate(a,1):
        row=[i]
        for j,d in enumerate(b,1):
            row.append(min(prev[j]+1,row[-1]+1,prev[j-1]+(c!=d)))
        prev=row
    return prev[-1],len(a)

def cut_scores(refs,cues):
    groups=[[] for _ in refs]
    for start,end,t in cues:
        if not 0<=start<end or not t.strip(): raise ValueError("Invalid cue")
        overlap=[max(0,min(b,end)-max(a,start)) for a,b,*_ in refs]
        if max(overlap)>0:groups[overlap.index(max(overlap))].append(t)
    result=[]
    for (a,b,truth,anchors),g in zip(refs,groups):
        hyp="".join(g);ed,n=cer(truth,hyp)
        found=[x for x in anchors if normalize(x) in normalize(hyp)]
        result.append(dict(start_s=a,end_s=b,reference_chars=n,hypothesis_chars=len(normalize(hyp)),
                           edits=ed,CER=round(ed/n,4),matched_anchors=found,expected_anchors=anchors,
                           cues=len(g),passed=(len(found)>=2 and ed/n<=0.50)))
    return result

def parse_srt(path):
    def moment(t):
        h,m,s,ms=map(int,re.split(r"[:,]",t))
        if m>=60 or s>=60 or ms>=1000: raise ValueError("Invalid time")
        return h*3600+m*60+s+ms/1000
    out=[]
    for i,block in enumerate(Path(path).read_text(encoding="utf-8").rstrip("\n").split("\n\n"),1):
        index,times,*body=block.splitlines();assert int(index)==i
        a,b=times.split(" --> ");out.append((moment(a),moment(b),"".join(body)))
    return out

def main():
    assert not sys.flags.optimize
    labels=json.loads(Path("distinct-references.json").read_text(encoding="utf-8"))
    refs=[(r["start_sample"]/16000,r["end_sample"]/16000,r["reference"],r["anchors"]) for r in labels]
    assert [r["id"] for r in labels]==[1607,1634,1628,1596]
    cues=parse_srt(sys.argv[1])
    for c in cues: assert c[1]<=refs[-1][1] and c[0]>=0
    scores=cut_scores(refs,cues)
    for r,s in zip(labels,scores): print("ACTUAL_SOURCE_UTTERANCE",r["row"],json.dumps(s,ensure_ascii=False))
    ed,n=cer("".join(r[2] for r in refs),"".join(c[2] for c in cues))
    print("ACTUAL_SOURCE_COVERAGE",sum(x["passed"] for x in scores),"/",len(scores),"global normalized character errors",ed,"of",n,"lastCueEnd",cues[-1][1])
    if os.environ.get("GITHUB_OUTPUT"):
        summary=f"{sum(s['passed'] for s in scores)}/4; CER {ed}/{n}; edits by clip "+",".join(f"{s['edits']}/{s['reference_chars']}" for s in scores)+f"; last cue {cues[-1][1]:.2f}s"
        with open(os.environ["GITHUB_OUTPUT"],"a") as f: print("coverage="+summary,file=f)
    # Negative control using THIS capture (remove final-clip cues); if timing-insensitive,
    # a "passing" transcript/scorer would mask the actual regression we are testing.
    truncated=[c for c in cues if (c[0]+c[1])/2<refs[-1][0]]
    assert not cut_scores(refs,truncated)[-1]["passed"], "Tail-omitted control falsely passed"
    assert all(s["passed"] for s in scores), "One or more known utterances not adequately represented in native timed export"
if __name__=="__main__": main()
