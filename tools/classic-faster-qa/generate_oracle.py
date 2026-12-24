#!/usr/bin/env python3
"""Generate deterministic input-stage parity fixtures, no speech, ASR weights, or network needed.
Usage: python generate_oracle.py /checkout/faster_whisper/vad.py DEST.tsv
Pass the exact vad.py from SYSTRAN/faster-whisper ed9a06cd89a93e47838f564998a6c09b655d7f43.
Only the reference VAD/packing functions are extracted; feed synthetic probabilities in place of inference.
"""
import ast
import hashlib
import itertools
from pathlib import Path
import random
import sys
import zlib
from dataclasses import dataclass
from typing import Dict, List, Optional, Tuple

import numpy as np

PIN = "cf788bf47ae41f117020338e4d2a2f041640ae8f6d75cf528c53a6536d55eaeb"


def main(src, dest):
    raw = Path(src).read_bytes()
    if hashlib.sha256(raw).hexdigest() != PIN:
        raise ValueError("wrong faster-whisper vad.py")
    keep = {"VadOptions", "get_speech_timestamps", "collect_chunks"}
    tree = ast.parse(raw)
    tree.body = [v for v in tree.body if getattr(v, "name", "") in keep]
    assert {v.name for v in tree.body} == keep
    ns = dict(np=np, dataclass=dataclass, Dict=Dict, List=List, Optional=Optional, Tuple=Tuple)
    exec(compile(tree, "pinned upstream vad.py", "exec"), ns)

    rng = random.Random(4310)
    rows = ["# name|source samples|probability runs (count:probability)|offset:samples:CRC32 per decoder window"]
    for index in range(53):
        if index == 0:
            samples=16000; probs=[0.]*(samples//512+1)
        elif index == 1:
            samples=1_920_000; probs=[1.]*(samples//512+1)
        elif index == 2:
            samples=512; probs=[0.,1.]
        else:
            samples=rng.randrange(1_800,1_920_001); probs=[]
            while len(probs) <= samples//512:
                probs.extend([rng.choice([0., .1, .34, .35, .49, .5, .51, .9, 1.])]*rng.randint(1,120))
            probs=probs[:samples//512+1]
        audio = np.arange(samples,dtype=np.float32)
        ns["get_vad_model"] = lambda: (lambda padded: np.asarray(probs, dtype=np.float32))
        opts=ns["VadOptions"](max_speech_duration_s=30,min_silence_duration_ms=160)
        spans=ns["get_speech_timestamps"](audio,opts)
        chunks,meta=ns["collect_chunks"](audio,spans,max_duration=30)
        assert sum(len(c) for c in chunks) == sum(s["end"]-s["start"] for s in spans)
        expected=[]
        for chunk,info in zip(chunks,meta):
            if len(chunk):  # empty features, no decoder invocation in transcribe.py
                off=round(info["offset"]*16000)
                assert len(chunk)==round(info["duration"]*16000)
                crc=zlib.crc32(chunk.astype("<f4",copy=False).tobytes())
                expected.append(f"{off}:{len(chunk)}:{crc:08x}")
        runs=",".join(f"{sum(1 for _ in run)}:{v:g}" for v,run in itertools.groupby(probs))
        rows.append(f"case-{index:02d}|{samples}|{runs}|"+",".join(expected))
    Path(dest).write_text("\n".join(rows)+"\n",encoding="ascii")
    print(f"{len(rows)-1} upstream oracle cases")

if __name__ == "__main__":
    main(*sys.argv[1:])
