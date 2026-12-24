"""Prepare four complete recordings from Google FLEURS ja_jp validation, CC BY 4.0.
Only those neutral spoken-language assets are read. No music, user media, synthesized
speech or generation. Each received WAV is byte-pinned. No media or signed URL logs.
"""
import hashlib, io, json, struct, sys, time, urllib.parse, urllib.request
from pathlib import Path
from concurrent.futures import ThreadPoolExecutor
import numpy as np
# Explicit row, sentence id, original source sample count, SHA of dataset-viewer float WAV,
# and transcript anchors chosen BEFORE inference. Ground truth never enters the recognizer.
ROWS = [
    (2,1607,127680,"88391f365cdecc51a56ef5f9322c441c0107ab8d0c6f7a3a09f2334ffe8c56ff",["村","散策","価値"]),
    (3,1634,193920,"091c2c7fc285593a60dc4b90db1c1c20cffa5a0551c8eb2e26df687dffbb1fd8",["日本","本州","世界"]),
    (9,1628,177600,"953b419115bc0b5bbc715ad98f228e09669c637358e6eda2e36343e068c3ec47",["手工芸","大量生産","歴史","骨董"]),
    (11,1596,153600,"717d69b3f1046b35bd38f0daa995e9c1c6d8333afd16eeb1764bb8d98d98845f",["哲学","ラテン","聖書","注目"]),
]
DATASET_REV = "70bb2e84b976b7e960aa89f1c648e09c59f894dd"
INDEX="https://datasets-server.huggingface.co/first-rows?dataset=google%2Ffleurs&config=ja_jp&split=validation"

def get(url,limit):
    for attempt in range(3):
        try:
            with urllib.request.urlopen(url,timeout=25) as r: data=r.read(limit+1)
            if len(data)>limit: raise ValueError("Unexpected source size")
            return data
        except OSError:
            if attempt==2: raise RuntimeError("Failed fetching authorized public FLEURS source") from None
            time.sleep(1+attempt)

def payload(wav,n):
    assert wav[:4]==b"RIFF" and wav[8:12]==b"WAVE" and len(wav)==8+struct.unpack_from("<I",wav,4)[0]
    j=12; data=None; fmt=None
    while j<len(wav):
        typ,l=struct.unpack_from("<4sI",wav,j); j+=8
        if j+l>len(wav): raise ValueError("Truncated WAV chunk")
        if typ==b"fmt ": fmt=struct.unpack_from("<HHIIHH",wav,j)
        if typ==b"data": data=wav[j:j+l]
        j+=l+(l%2)
    assert fmt==(3,1,16000,64000,4,32) and data is not None and len(data)==4*n
    x=np.frombuffer(data,"<f4");assert np.isfinite(x).all() and np.abs(x).max()<=1 and x.std()>0.0001
    return data

def main():
    assert not sys.flags.optimize
    meta=json.loads(get(INDEX,1_000_000))
    assert (meta["dataset"],meta["config"],meta["split"])==("google/fleurs","ja_jp","validation")
    def read(row):
        i,id,n,h,anchors=row
        entry=next(r for r in meta["rows"] if r["row_idx"]==i)["row"]
        assert (entry["id"],entry["num_samples"])==(id,n) and entry["raw_transcription"]
        a=next(s for s in entry["audio"] if s["type"]=="audio/wav");u=urllib.parse.urlsplit(a["src"])
        assert u.scheme=="https" and u.hostname=="datasets-server.huggingface.co" and u.path==f"/assets/google/fleurs/--/{DATASET_REV}/--/ja_jp/validation/{i}/audio/audio.wav"
        wav=get(a["src"],n*4+8192);assert hashlib.sha256(wav).hexdigest()==h
        return payload(wav,n),entry["raw_transcription"]
    with ThreadPoolExecutor(max_workers=4) as pool: clips=list(pool.map(read,ROWS))
    out=bytearray();labels=[]
    for (row,id,n,_,anchors),(pc,ref) in zip(ROWS,clips):
        if out: out+=b"\x00"*(12000*4) # 0.75s digital silence between complete recordings
        start=len(out)//4;out.extend(pc)
        labels.append(dict(row=row,id=id,start_sample=start,end_sample=start+n,reference=ref,anchors=anchors))
    assert len(out)==688800*4
    with open("distinct-ja.f32","xb") as f: f.write(out)
    with open("distinct-references.json","x",encoding="utf-8") as f: json.dump(labels,f,ensure_ascii=False)
    print("FOUR_DISTINCT_CC_BY_FLEURS",[(r["row"],r["id"],r["start_sample"],r["end_sample"]) for r in labels],"sourceSha256",hashlib.sha256(out).hexdigest())
if __name__=="__main__": main()
