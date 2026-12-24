#!/usr/bin/env python3
"""Actual scene-local Java ORT silence pass vs independent Python ONNX +
pinned stable-ts mask2timing; synthetic ASR word hypotheses, no ASR checkpoint.
The 66s fixture repeats existing CC-BY 4.0 neutral Japanese speech with 30s silence.
"""
import hashlib,sys,subprocess
from pathlib import Path
import numpy as np
import onnxruntime as ort
from generate_stable_timeline_cases import load
root=Path(sys.argv[1]); cp=sys.argv[2]
def check(path,sha):
    assert hashlib.sha256(path.read_bytes()).hexdigest()==sha,path
    return path
neutral=check(root/"neutral-ja.f32","826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd")
first=check(root/"silero-v6.onnx","914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9")
second=check(root/"stable-silero.onnx","f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31")
speech=np.fromfile(neutral,dtype="<f4")
raw=np.concatenate([speech,speech,np.zeros(480000,np.float32),speech,speech])
pcm=(np.clip(np.floor(raw*32768),-32768,32767)/32768).astype("<f4")
source=root/"fast-real-66s.f32";pcm.tofile(source)
check(source,"a896ff28f8f8595f1fadd6fc9022d2abfcefab30e8725a6239e7080cc5c7fd0a")
output=subprocess.check_output(["java","-Xmx2g","-cp",cp,"com.studiosubtitle.FastTimingRealCli",str(source),str(first),str(second)],text=True,timeout=300)
print(output,end="")
ns=load(root)
options=ort.SessionOptions();options.intra_op_num_threads=1;options.inter_op_num_threads=1;options.enable_cpu_mem_arena=False
sess=ort.InferenceSession(str(second),sess_options=options,providers=["CPUExecutionProvider"])
threshold={"CONSERVATIVE":.35,"BALANCED":.25,"AGGRESSIVE":.1}
scanned=0;rows=0;intervals=0
seen={s:[] for s in threshold}
for line in output.splitlines():
    f=line.split("\t")
    if f[0]=="F":
        assert len(seen[f[1]])==int(f[2])==int(f[4]) and f[5]=="false";continue
    sens,i,a,b,gate,masks=f;i,a,b=map(int,(i,a,b));seen[sens].append((i,a,b,gate))
    if gate=="NO_SPEECH_PLAN":
        assert not masks;continue
    clip=pcm[a:b]
    state=np.zeros((2,1,128),np.float32);ctx=np.zeros(64,np.float32);probs=[]
    for at in range(0,len(clip),512):
        chunk=clip[at:at+512]
        if len(chunk)<512:chunk=np.pad(chunk,(0,512-len(chunk)))
        inp=np.concatenate([ctx,chunk]).reshape(1,576)
        out,state=sess.run(None,{"input":inp,"state":state,"sr":np.array(16000,np.int64)})
        ctx=chunk[-64:];probs.append(float(out.item()))
    assert len(probs)==(len(clip)+511)//512
    times=ns["mask2timing"](np.array(probs)<threshold[sens],second_per_unit=.032,min_start=0.,max_end=round(len(clip)/16000,3))
    expected=[] if times is None else [(float(a),float(b)) for a,b in zip(*times)]
    got=[] if not masks else [tuple(map(float,m.split(","))) for m in masks.split(";")]
    assert got==expected,(sens,i,got,expected)
    scanned+=1;rows+=len(probs);intervals+=len(expected)
assert seen["AGGRESSIVE"]==[(0,0,303584,"MISSING_JAPANESE_MERGE_PHASES"),(1,292384,767488,"NO_SPEECH_PLAN"),(2,760864,1056000,"MISSING_JAPANESE_MERGE_PHASES")],seen
assert all(v and v[0][0]==0 for v in seen.values())
print(f"ACTUAL_FAST_SCENE_NATIVE_ORT: 3 profiles; {scanned} scanned nonempty scenes; {rows} independent source-time probability rows; {intervals} exact silence intervals; synthetic raw history verified; no ASR/no SRT")
