"""Bound the repeated-speech failure to capture content, not just a last cue timestamp.
Controls are experiments, not a replacement for WhisperJAV's configured decoder.
"""
import ast, hashlib, os, struct, sys
from pathlib import Path
import numpy as np
from tokenizers import Tokenizer
from acoustic_coverage import parse_srt, normalize

def raw(b):
    tag,ctl,frames,flags,next_,n,probs,pairs=struct.unpack_from("<4sIIIIIII",b)
    tag2,cap,count,score,no_speech=struct.unpack_from("<4sIIff",b,32)
    assert tag==b"CTA2" and tag2==b"CTL1" and not cap and ctl==20+count*4 and n==probs
    ids=struct.unpack_from("<"+"I"*count,b,52)
    return frames,flags,n,ids

def main():
    assert not sys.flags.optimize
    ref=Path("upstream/whisperjav_faster_whisper.py").read_bytes()
    assert hashlib.sha1(f"blob {len(ref)}\0".encode()+ref).hexdigest()=="c6120745c6e97dbcb62edc03014458121322fc3f"
    ns=next(v for n in ast.walk(ast.parse(ref)) if isinstance(n,ast.Dict) for k,v in zip(n.keys,n.values) if isinstance(k,ast.Constant) and k.value=="balanced" and isinstance(v,ast.Call) and getattr(v.func,"id","")=="FasterWhisperOptions")
    obs={k.arg:ast.literal_eval(k.value) for k in ns.keywords}
    for k,v in {"task":"transcribe","language":"ja","beam_size":2,"patience":1.2,"temperature":[0.],"initial_prompt":None,"condition_on_previous_text":False,"repetition_penalty":1.5,"no_repeat_ngram_size":3,"max_initial_timestamp":1.,"word_timestamps":True}.items(): assert obs[k]==v,k

    out=Path("corrected-multi");orig=Path("neutral-ja.f32").read_bytes();terminal=(out/"terminal-window.f32").read_bytes()
    assert terminal[-len(orig):]==orig
    x=np.frombuffer(orig,"<f4").astype(float)
    frames=x.reshape(-1,320)
    energies=(frames**2).mean(1)**.5
    # This is an energy observation on licensed speech, never an inferred transcription.
    print("REPEATED_FINAL_SOURCE",len(x)/16000,"s; 20ms windows above 0.1 of peak RMS:",int((energies>energies.max()*.1).sum()),"/",len(energies),"exact PCM suffix retained")

    paths=sorted(out.glob("window-*.cta2"),key=lambda p:int(p.stem.partition("-")[2]))
    f,flags,n,baseline=raw(paths[-1].read_bytes())
    assert f==len(terminal)//640 and flags==3
    text_ids=lambda ids:[k for k in ids if k<50257]
    assert n==len(text_ids(baseline))
    tok=Tokenizer.from_file("model/tokenizer.json")
    cues=parse_srt(out/"actual.srt")
    assert "".join(c[2] for c in cues)== "".join(tok.decode(text_ids(raw(p.read_bytes())[3])) for p in paths), "Raw-to-SRT text differs"
    print("FINAL_JNI_CAPTURE",f,"real frames;",n,"text IDs, no discarded text; final cue end",cues[-1][1],"fourth source begins at",32)
    lines=Path("repetition-controls.txt").read_text().splitlines()
    controls={int(t[0]):tuple(map(int,t[1:])) for l in lines if (t:=l.split()) and t[0] in ("0","1","2","3")}
    assert set(controls)=={0,1,2,3} and controls[0]==baseline,"Mismatched control baseline; do not interpret ablations"
    anchors=["多く","海外","ギャップ","入学","帰国"]
    names=["pinned","remove ngram restriction only","remove repetition penalty only","remove both"]
    abr=[]
    for i,r in sorted(controls.items()):
        txt=normalize(tok.decode(text_ids(r)))
        abr.append(str(len(text_ids(r)))+":"+str(txt.count(normalize("海外"))))
        ts=[round((k-50364)*.02,2) for k in r if k>=50364]
        print("SAME_ACTIVATION_CONTROL",names[i],"nText",len(text_ids(r)),"sourceAnchors",{a:txt.count(normalize(a)) for a in anchors},"timestamps",ts,"rawIdsSha",hashlib.sha256(struct.pack("<"+"I"*len(r),*r)).hexdigest())
    if os.environ.get("GITHUB_OUTPUT"):
        with open(os.environ["GITHUB_OUTPUT"],"a") as outp: print(f"repeat=last {cues[-1][1]:.2f}s vs source 32s; IDs:anchor counts pinned/ngram off/penalty off/both {','.join(abr)}",file=outp)
if __name__=="__main__": main()
