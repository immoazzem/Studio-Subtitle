"""Observe (do not replace) the original Whisper.transcribe loop and named Tiny model.
Original 43.05s source; oracle data are ephemeral and are NOT recognizer inputs.
"""
import base64, hashlib, inspect, sys
from pathlib import Path
import numpy as np
import torch
from wordpost_reference import check_source, slice_window, csv, b64

PCM_SHA='8bbe00f0d69a3996e6e7034c5949baf76c446af4c084e5c8bbb855c7d902b329'
def main(source,ck,pcm_path,output):
    from whisper import load_model
    from whisper.transcribe import transcribe
    from whisper.timing import find_alignment
    from whisper.audio import log_mel_spectrogram,N_SAMPLES
    check_source(source)
    assert inspect.getfile(transcribe)==str(source/'whisper/transcribe.py')
    data=pcm_path.read_bytes()
    assert len(data)==688800*4 and hashlib.sha256(data).hexdigest()==PCM_SHA
    pcm=np.frombuffer(data,'<f4').copy()
    model=load_model('tiny',device='cpu',download_root=str(ck.parent)).float().eval()
    d=output/'continuous';d.mkdir(exist_ok=True)
    (d/'pcm.f32').write_bytes(data)
    mel=log_mel_spectrogram(torch.from_numpy(pcm),80,padding=N_SAMPLES)
    assert list(mel.shape)==[80,4305+3000]
    mel.contiguous().numpy().astype('<f4').tofile(d/'mel-full.f32')
    lines,start=inspect.getsourcelines(transcribe)
    def line_at(fragment):
        matches=[i for i,v in enumerate(lines) if fragment in v];assert len(matches)==1,(fragment,matches)
        return start+matches[0]
    at_loop=line_at('while clip_idx < len(seek_clips):')
    at_dec=line_at('tokens = torch.tensor(result.tokens)')
    at_skip=line_at('seek += segment_size  # fast-forward')
    windows=[];current=None
    def finish(env):
        nonlocal current
        if current is None:return
        current.update(next_seek=int(env['seek']),reset=int(env['prompt_reset_since']),history=len(env['all_tokens']),
            last=float(env['last_speech_timestamp']))
        if current['next_seek']<=current['seek']:raise ValueError('Pinned source did not advance; no candidate.')
        windows.append(current);current=None
    def trace(frame,event,arg):
        nonlocal current
        if frame.f_code is find_alignment.__code__:
            # Captured before the caller mutates WordTiming for punctuation / duration.
            frame.f_trace_lines=False
            if event=='return':
                assert current is not None and not current['raw']
                current['raw']=[(v.word,list(v.tokens),int(round(v.start*50)),int(round(v.end*50)),float(v.probability)) for v in arg]
            return trace
        if frame.f_code is not transcribe.__code__:return None
        if event!='line':return trace
        e=frame.f_locals
        if frame.f_lineno==at_loop:finish(e)
        elif frame.f_lineno==at_dec:
            result=e['result']
            assert current is None and len(windows)<12
            current=dict(seek=int(e['seek']),frames=int(e['segment_size']),prompt=list(e['decode_options']['prompt']),
                tokens=list(result.tokens),ns=float(result.no_speech_prob),avg=float(result.avg_logprob),skip=0,raw=[])
        elif frame.f_lineno==at_skip:
            assert current is not None;current['skip']=1
        return trace
    try:
        sys.settrace(trace)
        with torch.inference_mode():
            result=model.transcribe(pcm,language='ja',task='transcribe',word_timestamps=True,
                condition_on_previous_text=False,temperature=(0.0,),beam_size=2,patience=1.0,
                fp16=False,max_initial_timestamp=0.0,no_speech_threshold=.72,logprob_threshold=-1.0,
                compression_ratio_threshold=2.2,verbose=None)
    finally:sys.settrace(None)
    assert current is None and len(windows)>=2 and windows[-1]['next_seek']>=4305
    rows=[];frozen=[]
    for w in windows:
        seek=w['seek'];frames=w['frames'];toks=w['tokens']
        own=[s for s in result['segments'] if s['seek']==seek]
        pending=[]
        if not w['skip']:
            e,_=slice_window(source,toks,seek,frames)
            original=[t for s in e['current_segments'] for t in s['tokens']]
            assert toks[:len(original)]==original
            pending=toks[len(original):]
        frozen.append(('INPUT',csv(toks),w['ns'],w['avg'],len(w['raw'])))
        frozen.extend(('RAW',b64(t),csv(ids),st,en,p) for t,ids,st,en,p in w['raw'])
        rows.append(('WIN',seek,frames,csv(w['prompt']),csv(toks),w['ns'],w['avg'],w['skip'],
                     w['next_seek'],w['reset'],w['history'],w['last'],csv(pending),len(own)))
        for s in own:
            rows.append(('SEG',s['id'],s['seek'],b64(s['text']),csv(s['tokens']),s['start'],s['end'],len(s['words'])))
            for word in s['words']:rows.append(('W',b64(word['word']),word['start'],word['end'],word['probability']))
        print('OFFICIAL_TINY_WINDOW',seek,frames,'to',w['next_seek'],'decoded',len(toks),'deferred',len(pending),
            'last_speech',w['last'],'skip',w['skip'],'reset',w['reset'],'segments',len(own),flush=True)
    rows.append(('FINAL',b64(result['text']),sum(len(s['tokens']) for s in result['segments'])))
    (d/'frozen.tsv').write_text(''.join('\t'.join(map(str,r))+'\n' for r in frozen),encoding='utf-8')
    (d/'events.tsv').write_text(''.join('\t'.join(map(str,r))+'\n' for r in rows),encoding='utf-8')
    from group_timeline_reference import run as group_oracle
    group_oracle(ck.parent/'whisperjav',d/'group.tsv',actual=result,pcm=data)
    print('OFFICIAL_TINY_MULTIPLE_WINDOWS',len(windows),len(result['segments']),sum(len(s['words']) for s in result['segments']),flush=True)
