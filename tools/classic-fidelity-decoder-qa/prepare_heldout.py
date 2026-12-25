"""Build bounded independent speech QA only (Google FLEURS CC BY 4.0).
https://huggingface.co/datasets/google/fleurs | https://creativecommons.org/licenses/by/4.0/
Eight complete neutral ja_jp validation recordings, unedited, in the order listed.
No repeats, inserted silence, model input labels, gap tuning or manufactured cut.
The data names two speaker categories, not eight unique people. See QA notes.
"""
import argparse
import concurrent.futures
import hashlib
import json
import struct
import time
import urllib.parse
import urllib.request
from pathlib import Path

REV = "70bb2e84b976b7e960aa89f1c648e09c59f894dd"
INDEX = "https://datasets-server.huggingface.co/first-rows?dataset=google%2Ffleurs&config=ja_jp&split=validation"
# Dataset row, sentence ID, sample count, source speaker category, WAV digest.
ROWS = (
    (13, 1615, 163200, 0, "66b2cadee94dcfd09ab9d64e0872510377435a855fcf93f27c296caecdefefec"),
    (14, 1546, 293760, 0, "fc1b9a913d0fd0dcc25b808b1260df4ae418463759922b59c24e0d2ab0d0e8df"),
    (15, 1641, 263040, 0, "074801df6ae4c087c00abe12a0e9271d8c9d8312ed862126064d57eca5ebc7b6"),
    (17, 1513, 135360, 0, "e2933f26c9648af52c6cb289b4e6fd5cc2ea8c43074df42397e509a4393afc0a"),
    (34, 1612, 130560, 1, "287ea58715c3a94b2751d960d823b67060878a6861ba7f5643dacc30fb2c8c8b"),
    (53, 1605, 232320, 1, "49e85a59bdf8236442731d514492ec0598749962d5145a58d4da46a3b2e84f19"),
    (59, 1554, 123840, 1, "d73d118bff278e8d63a7c8c0c61f7a13c9c2b29622561fadf3e8e4704c66a46d"),
    (81, 1646, 169920, 1, "bde4284b8a1b9b2f4f86d2afe0f0c1bb5e9a71a0be4963bb3a4c44cf6977928d"),
)
SOURCE_SHA = "7496292c34b533ec81d113dc6f257ac7a498bcb74677ac1027fc3a39ece7c9a2"

def check_manifest(rows):
    if (len(rows) != 8 or any(len({r[col] for r in rows}) != len(rows) for col in (0,1,4))
            or {r[3] for r in rows} != {0,1} or sum(r[2] for r in rows) != 1512000):
        raise ValueError("Need eight independently pinned, distinct recordings and sentences from both source speaker categories")

def float_payload(wav, samples):
    if len(wav) < 12 or wav[:4] != b"RIFF" or wav[8:12] != b"WAVE" or struct.unpack_from("<I",wav,4)[0] != len(wav)-8:
        raise ValueError("Invalid RIFF length")
    offset=12; fmt=None; data=None
    while offset < len(wav):
        if offset+8 > len(wav): raise ValueError("Truncated chunk header")
        kind, size=struct.unpack_from("<4sI",wav,offset);offset+=8
        if offset+size > len(wav): raise ValueError("Invalid chunk size")
        if kind == b"fmt ":
            if fmt is not None or size<16: raise ValueError("Invalid or repeated fmt")
            fmt=struct.unpack_from("<HHIIHH",wav,offset)
        elif kind == b"data":
            if data is not None: raise ValueError("Repeated data")
            data=wav[offset:offset+size]
        offset+=size+(size%2)
    if offset!=len(wav) or fmt!=(3,1,16000,64000,4,32) or data is None or len(data)!=samples*4:
        raise ValueError("Not a complete original 16 kHz mono Float32 recording")
    return data

def get(url, limit):
    for n in range(3):
        try:
            with urllib.request.urlopen(url,timeout=30) as res: body=res.read(limit+1)
            if len(body)>limit: raise ValueError("Source size exceeds bound")
            return body
        except OSError:
            if n==2: raise RuntimeError("Could not read the public pinned FLEURS source") from None
            time.sleep(n+1)

def acquire(destination, local=None):
    check_manifest(ROWS)
    if local is None:
        meta=json.loads(get(INDEX,1_000_000))
        if (meta["dataset"],meta["config"],meta["split"])!=("google/fleurs","ja_jp","validation"):
            raise ValueError("Unexpected dataset identity")
        feature=next(f for f in meta["features"] if f["name"]=="gender")
        if feature["type"]["names"][:2] != ["male","female"]: raise ValueError("Unexpected source speaker labels")
        entries={e["row_idx"]:e["row"] for e in meta["rows"]}
    def read(record):
        i,sentence,samples,category,digest=record
        if local is None:
            r=entries[i]
            if (r["id"],r["num_samples"],r["gender"])!=(sentence,samples,category):
                raise ValueError("Pinned source metadata changed")
            link=next(s["src"] for s in r["audio"] if s["type"]=="audio/wav")
            u=urllib.parse.urlsplit(link)
            if u.scheme!="https" or u.hostname!="datasets-server.huggingface.co" or u.path!=f"/assets/google/fleurs/--/{REV}/--/ja_jp/validation/{i}/audio/audio.wav":
                raise ValueError("Unexpected pinned asset destination")
            body=get(link,samples*4+8192)
        else:
            body=(local/f"{i}.wav").read_bytes()
        if hashlib.sha256(body).hexdigest()!=digest: raise ValueError(f"Unexpected bytes for row {i}")
        return float_payload(body,samples)
    with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool: pcm=b"".join(pool.map(read,ROWS))
    if len(pcm)!=1512000*4 or hashlib.sha256(pcm).hexdigest()!=SOURCE_SHA: raise ValueError("Assembled PCM differs")
    with destination.open("xb") as f: f.write(pcm)
    print("HELDOUT_SOURCE: 8 complete neutral recordings, 8 sentence IDs, 2 source speaker categories, 1512000 samples, raw_sha256="+SOURCE_SHA)

if __name__=="__main__":
    p=argparse.ArgumentParser();p.add_argument("destination",type=Path);p.add_argument("--cached-wavs",type=Path)
    a=p.parse_args();acquire(a.destination,a.cached_wavs)
