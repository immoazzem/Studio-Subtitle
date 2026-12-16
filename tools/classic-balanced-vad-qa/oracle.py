import ast,hashlib,logging,sys,subprocess
from pathlib import Path
import numpy as np

# FW source, WhisperJAV adapter/config, v4, v6, neutral, compiler command.
fw,adapter,config,v4,v6,pcm=map(Path,sys.argv[1:7])
def pin_git(path,digest):
    b=path.read_bytes()
    assert hashlib.sha1(f"blob {len(b)}".encode()+bytes(1)+b).hexdigest()==digest,path.name
    return b

fwsrc=pin_git(fw,"318583843df53dc878e95c4cc9cdd3c24bb0b17e")
adsrc=pin_git(adapter,"e189b96c3d3b6fe9cecb1514cb4bff47c1dc2397")
cf=pin_git(config,"bb912ca699a32a4332d7162f708b6f9604064dc2")
pin_git(v4,"e6db48d6e2a0797a2ec173c008384f7710189344")
assert hashlib.sha256(v6.read_bytes()).hexdigest()=="914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9"
assert hashlib.sha256(pcm.read_bytes()).hexdigest()=="826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd"

def module(blob,ignored,namespace):
    t=ast.parse(blob)
    t.body=[n for n in t.body if not(isinstance(n,ast.ImportFrom) and n.module==ignored)]
    exec(compile(t,"<pinned-source>","exec"),namespace)

f={"get_assets_path":lambda:str(v6.parent)}
module(fwsrc,"faster_whisper.utils",f)
assert v6.name=="silero_vad_v6.onnx"
v6_detector=f["get_vad_model"]()
a={"logger":logging.getLogger("probe"),"__file__":str(adapter)}
module(adsrc,"whisperjav.utils.logger",a)
a["model_path"]=lambda _:v4
assert a["DEFAULT_VAD_VERSION"]=="4.0"
v4_detector=a["_SileroONNXAdapter"]("4.0")
node=next(n.value for n in ast.walk(ast.parse(cf)) if isinstance(n,ast.Assign)
          and any(isinstance(t,ast.Name) and t.id=="presets" for t in n.targets))
presets=eval(compile(ast.fix_missing_locations(ast.Expression(node)),"<pinned presets>","eval"),{"FasterWhisperVADOptions":dict})
assert list(presets)==["conservative","balanced","aggressive"]
oracle=f["get_speech_timestamps"]
def actual(audio):
    p=np.pad(audio,(0,512-len(audio)%512))
    return v4_detector(p).reshape(-1),v6_detector(p).reshape(-1)

rng=np.random.default_rng(946)
neutral=np.fromfile(pcm,dtype="<f4")
fixtures={
    "neutral":np.concatenate([np.zeros(16000,np.float32),neutral,np.zeros(16000,np.float32)]),
    "quiet":np.concatenate([np.zeros(8000,np.float32),neutral*.03,np.zeros(8000,np.float32)]),
    "noise":rng.normal(0,.035,160000).astype(np.float32),
    "long_split":np.concatenate([neutral,neutral,np.zeros(3200,np.float32),neutral]),
}
rows=[]; wants=[]
def compare(label,audio,probs):
    f["get_vad_model"]=lambda: (lambda _: probs.copy())
    stats=[]
    for name,opts in presets.items():
        spans=oracle(audio,f["VadOptions"](**opts))
        rows.append(f"{name.upper()} {len(audio)} "+",".join(str(float(x)) for x in probs))
        wants.append(";".join(f"{b['start']}:{b['end']}" for b in spans))
        overlap=sum(max(0,a["end"]-b["start"]) for a,b in zip(spans,spans[1:]))
        duration=sum(b["end"]-b["start"] for b in spans)
        stats.append(f"{name}={len(spans)}/{duration}/{overlap}")
    print(label,*stats)
for kind,audio in fixtures.items():
    x,y=actual(audio)
    compare("v4/"+kind,audio,x)
    compare("v6/"+kind,audio,y)
# deterministic exact-threshold, padding sharing and hard/quiet long split controls
for label,probs in {
    "ties":np.tile([.50,.40,.30,.25,.10],20),
    "long_always_on":np.repeat(.95,800),
    "quiet_cut":np.tile(np.r_[np.repeat(.9,95),np.repeat(.01,6)],8),
    "pad_collision":np.r_[np.repeat(.9,20),np.repeat(.01,10),np.repeat(.9,20),np.repeat(.01,11)],
}.items():
    audio=np.zeros(len(probs)*512-17,np.float32)
    compare("synthetic/"+label,audio,probs.astype(np.float32))
got=subprocess.run(sys.argv[7:],input="\n".join(rows)+"\n",text=True,check=True,capture_output=True).stdout.splitlines()
assert got==wants, next((i for i,p in enumerate(zip(got,wants)) if p[0]!=p[1]),(len(got),len(wants)))
print("exact span comparisons",len(wants))
