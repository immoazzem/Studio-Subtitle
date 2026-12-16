import ast,logging,hashlib,struct,subprocess,sys
from pathlib import Path
import numpy as np

fw,adapter,model,neutral=map(Path,sys.argv[1:5])
def pin(path,oid):
    data=path.read_bytes()
    assert hashlib.sha1(f"blob {len(data)}".encode()+bytes(1)+data).hexdigest()==oid,path.name
    return data
def module(data,skip,env):
    tree=ast.parse(data)
    tree.body=[n for n in tree.body if not(isinstance(n,ast.ImportFrom) and n.module==skip)]
    exec(compile(tree,"<pinned oracle>","exec"),env)
f={}
module(pin(fw,"318583843df53dc878e95c4cc9cdd3c24bb0b17e"),"faster_whisper.utils",f)
a={"logger":logging.getLogger("oracle"),"__file__":str(adapter)}
module(pin(adapter,"e189b96c3d3b6fe9cecb1514cb4bff47c1dc2397"),"whisperjav.utils.logger",a)
pin(model,"e6db48d6e2a0797a2ec173c008384f7710189344")
assert hashlib.sha256(neutral.read_bytes()).hexdigest()=="826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd"
a["model_path"]=lambda _:model
ref=a["_SileroONNXAdapter"]("4.0")
opts=f["VadOptions"](threshold=.40,min_speech_duration_ms=100,max_speech_duration_s=6,
    min_silence_duration_ms=300,speech_pad_ms=400)
f["get_vad_model"]=lambda:ref
raw=np.fromfile(neutral,dtype="<f4")
rng=np.random.default_rng(13)
fixtures={
    "neutral":np.r_[np.zeros(16000,np.float32),raw,np.zeros(16000,np.float32)],
    "quiet":np.r_[np.zeros(8000,np.float32),raw*.03,np.zeros(8000,np.float32)],
    "noise":rng.normal(0,.035,160000).astype(np.float32),
    "aligned":raw[:4096],
    "one":raw[:1],
    "empty":raw[:0],
    "repeat-neutral":np.r_[np.zeros(16000,np.float32),raw,np.zeros(16000,np.float32)],
}
for name,wav in fixtures.items():
    expected=f["get_speech_timestamps"](wav,opts)
    reference=ref(np.pad(wav,(0,512-len(wav)%512))).reshape(-1)
    want=np.concatenate([reference,ref._h.reshape(-1),ref._c.reshape(-1)])
    q=Path("fixture.float32")
    wav.astype("<f4").tofile(q)
    sizes=(1,32,127) if name=="neutral" else (32,)
    for size in sizes:
        rawout=subprocess.check_output([*sys.argv[5:],str(model),str(q),str(size)])
        got=np.frombuffer(rawout,">f4",count=len(want))
        assert np.allclose(got,want,rtol=1e-5,atol=3e-6)
        count=struct.unpack_from(">i",rawout,len(want)*4)[0]
        spans=[struct.unpack_from(">qq",rawout,len(want)*4+4+16*i) for i in range(count)]
        assert spans==[(b["start"],b["end"]) for b in expected]
        elapsed=struct.unpack_from(">q",rawout,len(want)*4+4+16*count)[0]
        assert len(rawout)==len(want)*4+12+16*count
        print(name, "chunk",size,"frames",len(reference),"spans",count,
            "max state/prob error",round(np.max(np.abs(got-want)).item(),9),
            "host ms/frame (session included)",round(elapsed/1e6/len(reference),3))
q.unlink()
