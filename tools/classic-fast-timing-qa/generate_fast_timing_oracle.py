#!/usr/bin/env python3
"""Fast scene-source timing + historical stitch diagnostics, no real subtitle export.

Exercises pinned stable-ts restore, order, silence, and default regroup methods at
all three exact WhisperJAV Fast profile thresholds. Executes pinned WhisperJAV's
actual SRTStitcher with srt 3.5.3 on neutral synthetic Japanese cue fixtures.
Only temporary oracle files are produced, never user/project output.
"""
import ast, base64, gzip, hashlib, inspect, random, sys, tempfile
from pathlib import Path
from types import SimpleNamespace
from datetime import timedelta
from typing import List, Tuple
import numpy as np
import srt

import generate_stable_timeline_cases as timeline
from generate_default_regroup_cases import regroup_namespace, default_stages, encode

def b64(text): return base64.b64encode(text.encode()).decode()
def emit(path, lines): path.write_bytes(gzip.compress(("\n".join(lines)+"\n").encode(),mtime=0))

def timing_cases(source, dest):
    ns=timeline.load(source); regroup=regroup_namespace(source)
    # Reuse the existing pure fixture generator, changing only its test probe
    # threshold (not a single pinned implementation method is modified).
    fn=inspect.getsource(timeline.produce)
    assert fn.count("mask=np.asarray(probs)<.25")==1
    fn=fn.replace("def produce(ns,rng,index):","def produce(ns,rng,index,threshold):").replace("mask=np.asarray(probs)<.25","mask=np.asarray(probs)<threshold")
    scope=vars(timeline).copy(); exec(fn,scope)
    lines=["# profile plus pinned timing case, followed by all 7 default regroup snapshots where prior flags allow"]
    good=0
    for label,threshold in [("CONSERVATIVE",.35),("BALANCED",.25),("AGGRESSIVE",.1)]:
        rng=random.Random(88273)
        for i in range(32):
            row=scope["produce"](ns,rng,i,threshold)
            stages=[]
            if row[7]=="OK" and row[11]=="11":
                pieces=[]
                for rawseg in row[9].split("/") if row[9] else []:
                    _,body=rawseg.split(":",1)
                    words=[]
                    for w in body.split(";"):
                        text,ids,start,end,prob=w.split(",")
                        words.append(dict(word=text,tokens=list(map(int,ids.split("."))),start=float(start),end=float(end),probability=float(prob)))
                    pieces.append(words)
                stages=list(map(encode,default_stages(regroup,pieces)));good+=1
            lines.append("\t".join([label,*row,*stages]))
    emit(dest,lines)
    print("Fast local timing: 96 profile/cases; regroup 7 stages each for",good,"eligible cases")

def stitch_cases(source,dest):
    assert hashlib.sha256(Path(srt.__file__).read_bytes()).hexdigest()=="26c30c92f3b6624d6f135a2cef0f3065a969a6ccd6eb49b3ff42f20d1319dd3c"
    actual=source.read_bytes()
    assert hashlib.sha256(actual).hexdigest()=="5735ef396ecf6068bc77c0d3c55942f42f5bd80dcf3cb0cf2000018fa9980927"
    cls=next(n for n in ast.parse(actual).body if isinstance(n,ast.ClassDef) and n.name=="SRTStitcher")
    class Logger:
        def debug(self,*args):pass
        def warning(self,*args):pass
        def error(self,*args):raise AssertionError(args)
    scope=dict(Path=Path,List=List,Tuple=Tuple,timedelta=timedelta,srt=srt,logger=Logger())
    exec(compile(ast.Module(body=[cls],type_ignores=[]),"pinned WhisperJAV source", "exec"),scope)
    rng=random.Random(90444)
    lines=["# source samples / scene specs / local cues / all adjusted rows in srt ordering / prior-safe"]
    repair_count=0;drop_count=0;overlap_count=0
    for case in range(64):
        duration=8000; samples=duration*16
        # Padded overlapping scenes with rounded offset including binary floats
        # whose multiply-by-rate can truncate 1 sample. Scene input order shuffled.
        specs=[(0,0,3000),(1,2751,6070),(2,5903,8050)]
        scenes=[]
        for i,o,e in specs:
            start=int(o/1000*16000);end=min(samples,int(e/1000*16000))
            rows=[]
            for k in range(rng.randrange(1,5)):
                local_start=rng.choice([0,1,100,500,1000,1200,2200,2800,3200])
                length=rng.choice([0,-100,1,100,500,1300]) if case%3==0 else rng.choice([1,100,300,500])
                local_end=max(0,local_start+length)
                text="" if case%8==0 and k==0 else f"場面{i} 行{k}。"
                rows.append((k,local_start,local_end,text))
            cov=not(case%13==0 and i==1);bound=not(case%17==0 and i==2)
            scenes.append((i,o,e,start,end,cov,bound,rows))
        rng.shuffle(scenes)
        with tempfile.TemporaryDirectory() as temp:
            root=Path(temp); info=[]; refs=[]
            for i,o,e,start,end,cov,bound,rows in scenes:
                f=root/f"{i}.srt"
                # Write original raw records individually; composing here would
                # pre-drop zero/reversed durations before the actual stitcher.
                f.write_text("".join(srt.Subtitle(index=k+1,start=timedelta(milliseconds=a),end=timedelta(milliseconds=b),content=t).to_srt() for k,a,b,t in rows))
                info.append((f,o/1000))
            for i,o,e,start,end,cov,bound,rows in sorted(scenes,key=lambda s:s[1]):
                refs.extend((i,o,start,end,k,a,b,t) for k,a,b,t in rows)
            original=srt.compose; observed=[]
            def capture(rows,*a,**kw):
                observed.extend(rows);return original(rows,*a,**kw)
            srt.compose=capture
            try: count=scope["SRTStitcher"]().stitch(info,root/"result.srt")
            finally:srt.compose=original
            assert count==len(refs)==len(observed)
            composed=list(srt.parse((root/"result.srt").read_text()))
            keys={(sub.start,sub.end,sub.content) for sub in composed}
            expected=[];prev_end=None
            for sub in sorted(observed):
                i,o,start,end,k,a,b,t=refs[sub.index-1]
                aa=sub.start//timedelta(milliseconds=1);bb=sub.end//timedelta(milliseconds=1)
                assert aa==a+o and (sub.end-sub.start).total_seconds()>0
                repaired=bb!=b+o;would=(sub.start,sub.end,sub.content) in keys
                in_bounds=0<=a<=b and b*16<=end-start and 0<=aa<bb and bb*16<=samples
                repair_count+=repaired;drop_count+=not would
                if prev_end is not None and aa<prev_end:overlap_count+=1
                prev_end=bb
                expected.append((i,k,aa,bb,int(repaired),int(would),int(in_bounds)))
                assert sub.content==t
        scene_txt=";".join(",".join(map(str,(i,o,e,a,b,int(cov),int(bounds))))+":"+
            "/".join(",".join([str(k),str(x),str(y),b64(t)]) for k,x,y,t in rows) for i,o,e,a,b,cov,bounds,rows in scenes)
        safe=all(cov and bounds for _,_,_,_,_,cov,bounds,_ in scenes) and all(not r[4] and r[5] and r[6] for r in expected)
        lines.append("\t".join([str(samples),scene_txt,";".join(",".join(map(str,row)) for row in expected),str(int(safe))]))
    emit(dest,lines)
    print("Pinned actual historical stitcher: 64 cases,",repair_count,"repair records,",drop_count,"compose omissions,",overlap_count,"overlapping pairs preserved")

if __name__=="__main__":
    root=Path(sys.argv[1]); stitch=Path(sys.argv[2]); out=Path(sys.argv[3])
    timing_cases(root,out/"fast-profile-timing.tsv.gz")
    stitch_cases(stitch,out/"fast-historical-stitch.tsv.gz")
