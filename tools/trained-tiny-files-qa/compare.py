"""No gold enters Android. Hash exact provider SRT bytes against separate Linux inference + pinned lines.py."""
import hashlib
import runpy
import sys
from pathlib import Path
from types import SimpleNamespace as Obj

def clock(ms):
    return "%02d:%02d:%02d,%03d"%(ms//3600000,ms//60000%60,ms//1000%60,ms%1000)
def serial(rows,raw):
    assert rows and all(0<=a<b<=9000 and t.strip() for a,b,t in rows), "empty/out-of-source reference cues"
    def clean(s):
        lines=s.replace("\r\n","\n").replace("\r","\n").split("\n")
        return "\n".join(line if raw else line.strip() for line in lines if line.strip())
    return ("\n\n".join("%d\n%s --> %s\n%s"%(i,clock(a),clock(b),clean(t)) for i,(a,b,t) in enumerate(rows,1))+"\n").encode()

def compare(which,expect,provider):
    before=hashlib.sha256(expect).hexdigest();after=hashlib.sha256(provider).hexdigest()
    print(f"{which}: reference={len(expect)}B/{before} provider={len(provider)}B/{after} exact={expect==provider}")
    if expect!=provider:
        # Only the published neutral fixture is permitted in this run. Expose clocks/counts, not its transcript.
        for label,data in (("reference",expect),("provider",provider)):
            print(which,label,"boundaries",[s for s in data.decode().splitlines() if " --> " in s])
    return expect==provider

def reconstruct(root,tsv):
    sys.argv=["oracle.py",str(root)]
    pinned=runpy.run_path("tools/crisp-lines-qa/oracle.py")  # validates exact engine.py and lines.py SHA-256
    groups=[];n_tokens=n_words=0
    for line in tsv.splitlines():
        v=line.split("\t");kind=v.pop(0)
        if kind=="G":
            groups.append((int(v[0])//16,int(v[1])//16,[]));continue
        a,b=int(v[0]),int(v[1]);body=bytes.fromhex(v[2])
        segs=groups[-1][2]
        if kind=="S":
            segs.append(Obj(start=a/100,end=b/100,text=body.decode("utf-8","replace"),tokens=[],words=[],t0=a,t1=b));continue
        assert kind in ("T","W")
        at,bt=(a/100,b/100) if 0<=a<=b else (None,None)
        item=Obj(start=at,end=bt,confidence=-1.,text=body.decode("utf-8","replace"),raw_text=body)
        if kind=="T": segs[-1].tokens.append(item);n_tokens+=1
        else: segs[-1].words.append(item);n_words+=1
    raw=[];ed=[]
    for start,end,segs in groups:
        dur=end-start;assert dur>0
        for seg in segs:
            if not seg.text.strip():continue
            a=min(dur-1,10*min(max(0,seg.t0),dur//10))
            z=max(a+1,min(dur,10*min(max(0,seg.t1),dur//10))) if seg.t1>seg.t0 else dur
            raw.append((start+a,start+z,seg.text))
        out=pinned["rules"].tokens_rule(start/1000,end/1000,pinned["m"].segments_from_binding(segs),cut_at_pauses=False)
        ed.extend((round(a*1000),round(b*1000),label) for label,a,b in out)
    # Equality with the unaltered reference also requires no net change to this fixture's displayed
    # lines from the later product cleanup. This is not an oracle for every cleanup/filter case.
    print("INDEPENDENT Linux x86_64 CrispASR + WhisperJAV: groups",[(a,b) for a,b,_ in groups],"token records",n_tokens,"word records",n_words,"raw segments",len(raw),"display cues",len(ed))
    assert n_tokens>0 and ed and raw,"no real reference recognition"
    return raw,ed

def main(root):
    raw,ed=reconstruct(root,(root/"reference.tsv").read_text())
    ok1=compare("RAW",serial(sorted(raw,key=lambda x:x[0]),True),(root/"provider.raw.srt").read_bytes())
    ok2=compare("EDITABLE",serial(ed,False),(root/"provider.edited.srt").read_bytes())
    # These five topical anchors come from the published Japanese FLEURS validation sentence 1519,
    # NOT the oracle/app result; the 9-second excerpt is shorter than the whole sentence. Not CER.
    display=(root/"provider.edited.srt").read_text()
    joined="".join(c for c in display if not c.isspace())
    anchors=[x for x in ("海外","大学","コース","進学","ギャップ") if x in joined]
    print("PUBLISHED-SENTENCE ANCHORS present:",len(anchors),"/5",anchors)
    assert ok1 and ok2,"Independent exact SRT differential failed; no cross-platform acceptance"
    assert anchors,"No independently identified topic anchor in excerpt; no recognizable-speech claim"

def selftest():
    b=serial([(190,390," 朝。"),(5000,5310,"大学")],True)
    assert b.startswith(b"1\n00:00:00,190 --> 00:00:00,390\n ") and b.endswith("\n大学\n".encode())
    assert compare("EXACT CONTROL",b,b)
    assert not compare("CHANGED TIME CONTROL",b,b.replace(b"00,190",b"00,191"))
    assert not compare("CHANGED TEXT CONTROL",b,b.replace("大学".encode(),"学大".encode()))
    assert not compare("CHANGED RAW SPACING CONTROL",b,b.replace(b"\n ",b"\n"))
    print("Comparator controls reject millisecond, text and raw-spacing changes.")
if __name__=="__main__":
    if sys.argv[1:]==["--selftest"]:selftest()
    else:main(Path(sys.argv[1]))
