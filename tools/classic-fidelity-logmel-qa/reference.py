"""Pinned OpenAI CPU reference; executes original transcribe mel/seek/window assignments.
No ASR checkpoint, decoder, generated speech, music or private audio. Original fixture provenance
is in tools/classic-ct2-qa and the earlier verified FireRed grouping QA.
"""
import ast, hashlib, importlib, sys, types, zlib
from pathlib import Path
import numpy as np
import torch

whisper, neutral, dest = map(Path,sys.argv[1:4])
dest.mkdir(exist_ok=True,parents=True)
def sha(p):return hashlib.sha256(p.read_bytes()).hexdigest()
pins={'audio.py':'36ed287b2de3eaf40207cd2a44a8d45d57ea5c212a39df07401d4fcb4d5a5a1a','transcribe.py':'176f5ab30e961bec2a7872f5701a1f5bf3cbfc77946e50512f0f0cf00a1ceacf','utils.py':'f46aa555363ab42a455cd7c7f8c108dc2f69c5a94c6354c73ae96d671d9b1c37','assets/mel_filters.npz':'7450ae70723a5ef9d341e3cee628c7cb0177f36ce42c44b7ed2bf3325f0f6d4c'}
for p,h in pins.items():assert sha(whisper/p)==h,p
assert torch.__version__=='2.11.0+cpu'
assert sha(neutral)=='826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd'
pkg=types.ModuleType('openai_whisper_ref');pkg.__path__=[str(whisper)];sys.modules[pkg.__name__]=pkg
audio=importlib.import_module(pkg.__name__+'.audio')
tree=ast.parse((whisper/'transcribe.py').read_text())
fn=next(n for n in tree.body if isinstance(n,ast.FunctionDef) and n.name=='transcribe')
def assignments(names,start=0):
    selected=[n for n in ast.walk(fn) if isinstance(n,ast.Assign) and n.lineno>=start and any(isinstance(t,ast.Name) and t.id in names for t in n.targets)]
    return compile(ast.Module(sorted(selected,key=lambda n:n.lineno),type_ignores=[]),str(whisper/'transcribe.py'),'exec')
front=assignments({'mel','content_frames'})
win=assignments({'segment_size','mel_segment'},280)
assert len([n for n in ast.walk(fn) if isinstance(n,ast.Assign) and n.lineno>=280 and any(isinstance(t,ast.Name) and t.id=='mel_segment' for t in n.targets)])==2
rng=np.random.default_rng(43779); raw=np.fromfile(neutral,'<f4'); rows=[]
def build(name,v,where=None):
    v=np.asarray(v,dtype='<f4').copy();d=dest/name;d.mkdir(exist_ok=True)
    g=dict(audio=v,model=types.SimpleNamespace(dims=types.SimpleNamespace(n_mels=80),device=torch.device('cpu')),dtype=torch.float32,N_FRAMES=audio.N_FRAMES,N_SAMPLES=audio.N_SAMPLES,log_mel_spectrogram=audio.log_mel_spectrogram,pad_or_trim=audio.pad_or_trim)
    exec(front,g);mel=g['mel'];content=g['content_frames'];assert mel.shape==(80,3000+len(v)//160) and content==len(v)//160
    mel.numpy().astype('<f4').tofile(d/'padded.f32')
    if where is None:v.tofile(d/'pcm.f32')
    if name=='silent1hop':
        assert (mel==-1.5).all()
    sizes=[]
    windows=[(s,content) for s in range(0,content,3000)]
    if content>7: windows.append((2,7))
    for i,(seek,end) in enumerate(windows):
        g.update(seek=seek,seek_clip_end=end);exec(win,g);out=g['mel_segment'];take=g['segment_size']
        assert tuple(out.shape)==(80,3000) and (out[:,take:]==0).all()
        if name=='silent1hop':assert (torch.abs(out-mel[:,:3000])).max()==1.5
        out.numpy().astype('<f4').tofile(d/f'encoder-{i}.f32');sizes.append(f'{seek}:{end}:{take}')
    return '\t'.join([name,str(len(v)),str(content),','.join(sizes) or '-',*(where or ['-']*4)])
def add(name,v,where=None):rows.append(build(name,v,where))
add('one',np.array([.31]));add('subhop',np.ones(159)*.05)
add('silent1hop',np.zeros(160));add('right-impulse',np.r_[np.zeros(318),.8])
add('reflect-left',np.r_[.75,np.zeros(480)]);add('fractional',rng.uniform(-.8,.8,30479))
add('near-floor',rng.uniform(-1e-5,1e-5,4816));add('neutral-fleurs',raw)
# Changing only a late, out-of-window peak must raise the global normalization floor.
long=np.zeros(480481,dtype='<f4');long[-200:]=rng.uniform(-.9,.9,200)
add('late-peak',long)
lp=np.fromfile(dest/'late-peak'/'padded.f32','<f4').reshape(80,-1)
assert lp[0,0]>-1.4
if len(sys.argv)>4:
    real=Path(sys.argv[4])
    for name,mode in [r.split('\t') for r in (real/'cases.tsv').read_text().splitlines()]:
        root=real/name
        scenes=[root] if mode=='direct' else [root/f'scene-{r.split(chr(9))[0]}' for r in (root/'scenes.tsv').read_text().splitlines()]
        for d in scenes:
            path=d/('source.f32' if mode=='direct' else 'scene.f32');pcm=np.fromfile(path,'<f4')
            for s in ['CONSERVATIVE','BALANCED','AGGRESSIVE']:
                groups=(d/(s+'.tsv')).read_text().strip().split('\t')[8]
                if groups=='-':continue
                for i,group in enumerate(groups.split(';')):
                    fields=group.split(',');lo,hi=map(int,fields[3:5]);v=pcm[lo:hi]
                    assert f'{zlib.crc32(v.tobytes()):08x}'==fields[5]
                    add('group-%02d'%len(rows),v,[str(path.relative_to(real)),s,str(i),fields[5]])
    assert len(rows)-9==38, 'Pinned fixture group count changed; inspect before claiming equivalence.'
(dest/'cases.tsv').write_text('\n'.join(rows)+'\n')
print('OPENAI_PINNED_REFERENCE',len(rows),'torch',torch.__version__,'actual Python log_mel_spectrogram, transcribe assignments, geometry and counterexamples passed')
