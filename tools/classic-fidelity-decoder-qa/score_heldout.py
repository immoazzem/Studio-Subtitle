"""Independent CPU torch.log_softmax labels. Only licensed speech and synthetic floats; no scores ship in the Android scorer."""
from pathlib import Path
import hashlib, platform
import numpy as np
import torch

def write_checks(d, model, x):
    from whisper.audio import log_mel_spectrogram,pad_or_trim,N_SAMPLES,N_FRAMES
    from whisper.decoding import DecodingTask,DecodingOptions
    bounds = sorted(d.glob('filtered-*.f32'), key=lambda f: int(f.stem.split('-')[1]))
    labels = []
    def checkrows(name, a, save=True):
        a = a.detach().cpu().float().contiguous()
        assert a.shape[-1] == 51865
        if save: a.numpy().astype('<f4',copy=False).tofile(d/(name+'.f32'))
        scores = torch.log_softmax(a, -1)
        v,t=scores.topk(4,-1)
        assert torch.all(v[:,:3]>v[:,1:]), 'source top-k tie; not an exact-order fixture'
        for j,(vs,ids) in enumerate(zip(v.tolist(),t.tolist())):
            h=hashlib.sha256(scores[j].numpy().astype('<f4',copy=False).tobytes()).hexdigest()
            labels.append('\t'.join(map(str,[name,j,*sum(([i,z] for i,z in zip(ids[:3],vs[:3])),[]),h])))
    for f in bounds:
        checkrows(f.stem,torch.from_numpy(np.fromfile(f,'<f4').reshape(2,-1)),False)
    # Held out: different boundaries/audio (the earlier regression was a repeated group spanning joins).
    h=x[8011:54419].copy()
    mel=log_mel_spectrogram(torch.from_numpy(h),80,padding=N_SAMPLES);mel=pad_or_trim(mel[:,:mel.shape[-1]-N_FRAMES],N_FRAMES)[None,...]
    task=DecodingTask(model,DecodingOptions(language='ja',temperature=0.,beam_size=2,patience=1.,fp16=False,max_initial_timestamp=0.))
    upd=task.decoder.update; seen=[]
    def capture(tokens,logits,sums):
        i=len(seen);seen.append(i)
        if i in (0,1,2,4,8): checkrows('hold-speech-'+str(i),logits)
        return upd(tokens,logits,sums)
    task.decoder.update=capture
    with torch.inference_mode(): task.run(mel)
    assert len(seen)>8
    # Fingerprint reduction width using full-vocabulary FP32 rows and the wheel, not a CPU name.
    # Compare candidate lane sums only where mathematically distinguishable. The actual
    # acceptance below compares every normalized bit against torch (never a width emulator).
    rng=np.random.default_rng(2441); votes={k:0 for k in [1,2,4,8,16]}
    for i in range(20):
        row=rng.uniform(-18.,-5.,51865).astype('<f4')
        row[[0,517,51863,51864]]=[0.,-0.71,-2.,-3.3]
        if i%3==0: row[4::5]=-np.inf
        if i%5==2: row[68:176]=np.linspace(-110.,-85.,108,dtype=np.float32)
        if i%5==3: row+=np.float32(3500.)
        a=torch.from_numpy(row); checkrows('hold-syn-'+str(i),a[None,:])
        ex=torch.exp(a-a.max()).numpy(); ref=-torch.log_softmax(a,-1).max().item()
        errors={}
        for w in votes:
            tail=(-len(ex))%w; l=np.add.accumulate(np.pad(ex,(0,tail)).reshape(-1,w),axis=0,dtype=np.float32)[-1]
            while len(l)>1: n=len(l)//2;l=l[:n]+l[n:]
            errors[w]=abs(np.log(float(l[0]))-ref)
        best=sorted(errors,key=errors.get)
        if errors[best[0]]+4e-7<errors[best[1]]: votes[best[0]]+=1
    cap=torch.backends.cpu.get_cpu_capability()
    print('ARM_SCORE_ISA arch=',platform.machine(),'torch=',torch.__version__,'ATen capability=',cap,'discriminating-lane-votes=',votes,flush=True)
    assert platform.machine()=='aarch64' and torch.__version__=='2.11.0+cpu'
    assert votes[4]>=8 and not any(n for k,n in votes.items() if k!=4), votes
    (d/'oracle.tsv').write_text('\n'.join(labels)+'\n')
