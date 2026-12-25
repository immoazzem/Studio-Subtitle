"""Exact upstream ARM beam ranked-score isolation for an already detector-verified five-second group.
Inputs are a pinned CC BY neutral clip plus silence only. Not a transcript or standalone parity claim.
"""
from pathlib import Path
import hashlib,sys,math
import numpy as np
import torch
sys.path.insert(0,str(Path(sys.argv[1]).resolve()))
import whisper
from whisper.audio import log_mel_spectrogram,pad_or_trim,N_SAMPLES,N_FRAMES
from whisper.decoding import DecodingTask,DecodingOptions
src=Path(sys.argv[1]);pcmfile=Path(sys.argv[2]);ck=Path(sys.argv[3]);d=Path(sys.argv[4]);d.mkdir(exist_ok=True)
sha=lambda x:hashlib.sha256(x).hexdigest()
assert sha((src/'whisper/decoding.py').read_bytes())=='94084fedc5af74cabf8e1883a85552700057081f00ea669ad49435ecb29039db'
assert sha(pcmfile.read_bytes())=='826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd'
x=np.fromfile(pcmfile,'<f4');case=np.concatenate([np.tile(x,4),np.zeros(512000,'<f4'),np.tile(x,4)])
case=np.floor(np.clip(case,-1,32767/32768)*32768).astype('<i2').astype('<f4')/32768
assert sha(case.tobytes())=='e1e6ee85a492082525369726b6c61fa58f22a2ed9c139d231128231d527dfe0b'
# Measured existing job 159907180241 confirmed byte-for-byte native/pinned equality, hash and size.
view=case[1114464:1194464].copy();assert sha(view.tobytes())=='8c7c7612fc966025e6526dbf2c4bcd7c3a51186ba2b2819a85a02cf398e53cf5'
assert sha(ck.read_bytes())=='65147644a518d12f04e32d6f3b26facc3f8dd46e5390956a9424a650c0ce22b9'
torch.set_num_threads(1);torch.set_num_interop_threads(1);model=whisper.load_model('tiny',device='cpu',download_root=str(ck.parent)).float().eval()
mel=log_mel_spectrogram(torch.from_numpy(view),80,padding=N_SAMPLES);mel=pad_or_trim(mel[:,:mel.shape[-1]-N_FRAMES],N_FRAMES)[None,...]
task=DecodingTask(model,DecodingOptions(language='ja',task='transcribe',temperature=0.,beam_size=2,patience=1.,fp16=False,without_timestamps=False,max_initial_timestamp=0.,prompt=[]))
upd=task.decoder.update;lines=[]; tops=[]
def hook(tokens,logits,sums):
    step=len(lines); mode=logits.float();mode.contiguous().cpu().numpy().astype('<f4',copy=False).tofile(d/f'filtered-{step}.f32')
    v,t=torch.log_softmax(mode,-1).topk(3,-1);before=sums.tolist();ids=t.tolist();score=v.tolist()
    nxt,ok=upd(tokens,logits,sums)
    for j in range(2): tops.append('\t'.join(map(str,[step,j,before[j],*sum(([i,p] for i,p in zip(ids[j],score[j])),[])])))
    lines.append('\t'.join([str(int(ok)),*(','.join(map(str,r[task.sample_begin:])) for r in nxt.tolist())]));return nxt,ok
task.decoder.update=hook
with torch.inference_mode():result=task.run(mel)[0]
assert len(lines)==34 and len(result.tokens)==33 and lines[-1].startswith('1\t')
(d/'steps.tsv').write_text('\n'.join(lines)+'\n');(d/'top.tsv').write_text('\n'.join(tops)+'\n');(d/'winner.txt').write_text(','.join(map(str,result.tokens)))
print('SCORE_BOUNDARY_REFERENCE frames',len(lines),'winningIDs',len(result.tokens),'source_audio_SHA256',sha(view.tobytes()))

if '--strict' in sys.argv[5:]:
    from score_heldout import write_checks
    write_checks(d,model,x)
