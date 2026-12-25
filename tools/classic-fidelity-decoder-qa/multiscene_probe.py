"""Read-only instrumentation of the original cached PyTorch beam for one real failing group.
Transient QA data only. Never seeds the normal native end-to-end source-clock test.
"""
import hashlib
from contextlib import contextmanager
from unittest.mock import patch
import torch
from whisper.audio import log_mel_spectrogram, pad_or_trim, N_SAMPLES, N_FRAMES
from whisper.decoding import DecodingOptions, DecodingTask

@contextmanager
def observe_first_window(model):
    records=[]; original=model.decode
    def observe(mel, options):
        r=original(mel, options)
        if not records: records.append((mel.detach().clone(),list(r.tokens)))
        return r
    with patch.object(model,'decode',new=observe): yield records

@torch.inference_mode()
def capture(model, pcm, observed, dest):
    dest.mkdir(exist_ok=True)
    original=pcm.astype('<f4',copy=False).tobytes();(dest/'pcm.f32').write_bytes(original)
    def f32(t,path): t.detach().float().contiguous().cpu().numpy().astype('<f4',copy=False).tofile(path)
    mel=log_mel_spectrogram(torch.from_numpy(pcm),80,padding=N_SAMPLES)
    mel=pad_or_trim(mel[:,:mel.shape[-1]-N_FRAMES],N_FRAMES)[None,...]
    assert len(observed)==1 and torch.equal(mel[0],observed[0][0]), 'Probe MEL differs from the actual transcribe window'
    f32(mel,dest/'torch-mel.f32');f32(model.encoder(mel),dest/'torch-features.f32')
    task=DecodingTask(model,DecodingOptions(language='ja',task='transcribe',temperature=0.,beam_size=2,
         patience=1.,fp16=False,without_timestamps=False,max_initial_timestamp=0.,prompt=[]))
    original_logits=task.inference.logits;original_update=task.decoder.update;rows=[]
    def logits(tokens, features):
        out=original_logits(tokens,features);assert out.shape[0]==2 and out.shape[-1]==51865
        f32(out[:,-1,:],dest/f'raw-{len(rows)}.f32');return out
    def update(tokens, filtered, sums):
        assert list(filtered.shape)==[2,51865] and len(rows)<224
        f32(filtered,dest/f'filtered-{len(rows)}.f32')
        seqs,complete=original_update(tokens,filtered,sums)
        rows.append((int(complete),*(','.join(map(str,seq[task.sample_begin:])) for seq in seqs.tolist())))
        return seqs,complete
    task.inference.logits=logits;task.decoder.update=update
    result=task.run(mel)[0];assert rows and rows[-1][0]==1
    (dest/'steps.tsv').write_text('\n'.join('\t'.join(map(str,r)) for r in rows)+'\n')
    (dest/'winner.txt').write_text(','.join(map(str,result.tokens)))
    # This probe addresses the precise seek-0 raw failure, not an alternate transcription recipe.
    assert list(result.tokens)==observed[0][1], 'Probe does not reproduce the upstream transcribe beam winner'
    print('MULTISCENE_PROBE_REFERENCE sha256',hashlib.sha256(original).hexdigest(),'samples',len(pcm),'beam_steps',len(rows),'winner_tokens',len(result.tokens),flush=True)
