#!/usr/bin/env python3
"""Small independent native Kaldi frontend oracle. Official 0.0.2
KaldifeatFbank/CMVN AST, Python wheel 1.22.3, exact small stats and
licensed neutral fixture. No recognition model needed."""
import ast,hashlib,math,os,sys
from pathlib import Path
import kaldiio,kaldi_native_fbank as knf,numpy as np,soundfile as sf
core,cmvn,neutral,out=map(Path,sys.argv[1:])
assert knf.__version__=='1.22.3' and np.__version__=='2.5.2' and sf.__version__=='0.12.1'
for file,sha in [(core,'4c156976a7f3ffe26ec669022516028fd59978c685922a5a26ccf4fe72307960'),(cmvn,'c87f6f13edf0f0ec7535ddfc9cc3387d9268cb234b70182d566c5e2edf3ca473'),(neutral,'826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd')]:
    assert hashlib.sha256(file.read_bytes()).hexdigest()==sha
tree=ast.parse(core.read_bytes())
nodes=[n for n in tree.body if isinstance(n,ast.ClassDef) and n.name in ('KaldifeatFbank','CMVN')]
assert len(nodes)==2
ns=dict(knf=knf,kaldiio=kaldiio,np=np,sf=sf,math=math,os=os)
exec(compile(ast.Module(body=nodes,type_ignores=[]),'exact FireRed 0.0.2 frontend','exec'),ns)
fbank=ns['KaldifeatFbank'](num_mel_bins=80,frame_length=25,frame_shift=10,dither=0)
norm=ns['CMVN'](str(cmvn))
speech=np.fromfile(neutral,dtype='<f4')
cases=[('source-neutral',speech),('quiet-source',speech*.1),('very-quiet-source',speech*.0001),('true-silence',np.zeros(32678,np.float32)),('minimum-two-frames',speech[32000:32560]),('tail-exact-frame',speech[:32720]),('tail-fractional',speech[:32721]),('long-source',np.concatenate([speech,speech,np.zeros(480000,np.float32),speech,speech]))]
# Test numeric PCM bounds as sample-domain edge cases, not a listening fixture.
edge=speech[:560].copy()
edge[:13]=np.array([-1,-.99999994,-.5,-1/32768,-.5/32768,-1e-9,0,1e-9,.5/32768,1/32768,.5,.99999994,1],np.float32)
cases.append(('pcm16-extrema',edge))
out.mkdir(exist_ok=True,parents=True); rows=[]
for name,x in cases:
    d=out/name;d.mkdir(exist_ok=True)
    x.astype('<f4').tofile(d/'source.f32')
    sf.write(d/'reference.wav',x,16000,subtype='PCM_16')
    pcm,sr=sf.read(d/'reference.wav',dtype='int16');assert sr==16000
    pcm.astype('<i2').tofile(d/'pcm.i16')
    raw=fbank((sr,pcm));features=norm(raw).astype('<f4')
    assert raw.dtype==np.float32 and raw.shape==((len(pcm)-400)//160+1,80)
    raw.astype('<f4').tofile(d/'raw.f32');features.tofile(d/'normalized.f32')
    rows.append(name)
    print('FIDELITY_FBANK_REFERENCE',name,len(pcm),'samples',len(raw),'frames',flush=True)
(out/'cases.txt').write_text('\n'.join(rows)+'\n')
