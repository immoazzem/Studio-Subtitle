"""Reference bounded to the pinned unmodified window slicing + add_word_timestamps.
Synthetic tests inject *raw* alignments only. Real cases call the real named model.
No handwritten Python copy of timestamp heuristics is used as ground truth.
"""
from pathlib import Path
import ast, base64, copy, hashlib, random
from types import SimpleNamespace
import numpy as np

EOT, TS = 50257, 50364


def check_source(source):
    expected = {
        'timing.py': 'bb091c973c428697012f0f8d1b4f5f3a605cd93c5d1c129957f712a6a878a59c',
        'transcribe.py': '176f5ab30e961bec2a7872f5701a1f5bf3cbfc77946e50512f0f0cf00a1ceacf',
        'utils.py': 'f46aa555363ab42a455cd7c7f8c108dc2f69c5a94c6354c73ae96d671d9b1c37'}
    for name, digest in expected.items():
        assert hashlib.sha256((source/'whisper'/name).read_bytes()).hexdigest() == digest


def slice_window(source, ids, seek, frames):
    import torch
    # Compile exactly the upstream timestamp-token block, including its pending-tail policy.
    fn=next(n for n in ast.parse((source/'whisper/transcribe.py').read_text()).body if isinstance(n,ast.FunctionDef) and n.name=='transcribe')
    loop=next(n for n in ast.walk(fn) if isinstance(n,ast.While) and
              any(isinstance(m,ast.AnnAssign) and ast.unparse(m.target)=='timestamp_tokens' for m in n.body))
    i=next(i for i,n in enumerate(loop.body) if isinstance(n,ast.AnnAssign) and ast.unparse(n.target)=='timestamp_tokens')
    j=next(j for j,n in enumerate(loop.body[i:],i) if isinstance(n,ast.If) and ast.unparse(n.test)=='word_timestamps')
    env=dict(torch=torch,tokens=torch.tensor(ids,dtype=torch.int64),tokenizer=SimpleNamespace(timestamp_begin=TS),seek=seek,
             result=None,current_segments=[],time_precision=320/16000,time_offset=seek*160/16000,
             segment_size=frames,segment_duration=frames*160/16000,input_stride=2,
             new_segment=lambda *,start,end,tokens,result:dict(seek=seek,start=start,end=end,tokens=tokens.tolist()))
    exec(compile(ast.Module(body=loop.body[i:j],type_ignores=[]),'pinned-transcribe-window','exec'),env)
    wd=loop.body[j].body
    # After real alignment the upstream word-end seek override and final last-speech
    # update apply before any optional hallucination filtering (disabled in this diagnostic).
    adjust=[next(n for n in wd if isinstance(n,ast.If) and ast.unparse(n.test)=='not single_timestamp_ending')]
    last=next(k for k,n in enumerate(wd) if isinstance(n,ast.Assign) and ast.unparse(n.targets[0])=='last_word_end')
    adjust+=wd[last:last+2]
    return env,compile(ast.Module(body=adjust,type_ignores=[]),'pinned-post-seek','exec')


def b64(s):return base64.b64encode(s.encode()).decode() or '-'
def csv(ids):return ','.join(map(str,ids)) or '-'
def rows(case,output,append=False):
    with case.open('a' if append else 'w',encoding='utf-8') as f:
        for row in output:f.write('\t'.join(map(str,row))+'\n')

def expected(env,postcode,original_ids,frames,last,calc):
    from whisper.utils import get_end
    orig_seek=env['current_segments'][0]['seek']
    committed=[t for s in env['current_segments'] for t in s['tokens']]
    assert committed==original_ids[:len(committed)]
    lines=[('PLAN',csv(original_ids[len(committed):]),env['seek'],int(env['single_timestamp_ending']))]
    spans=env['current_segments']
    lines.extend(('SPAN',csv(s['tokens']),s['start'],s['end']) for s in spans)
    calc(spans)
    env.update(get_end=get_end,last_speech_timestamp=last,FRAMES_PER_SECOND=100)
    exec(postcode,env)
    for s in spans:
        lines.append(('OUT',s['start'],s['end'],len(s['words'])))
        lines.extend(('W',b64(w['word']),w['start'],w['end'],w['probability']) for w in s['words'])
    lines.append(('CURSOR',env['seek'],env['last_speech_timestamp']))
    return lines

def actual(model, tok, mel, source, d, ids,frames):
    from whisper import timing
    # Use the actual named checkpoint again with only the text belonging to
    # current_segments, NOT raw words from the earlier full-text timing check.
    env,code=slice_window(source,ids,0,frames)
    result=expected(env,code,ids,frames,0.,lambda segments:timing.add_word_timestamps(
        segments=segments,model=model,tokenizer=tok,mel=mel,num_frames=frames,last_speech_timestamp=0.))
    rows(d/'post-real.tsv',result)
    print('OFFICIAL_POST_WINDOW',d.name,'spans',len(env['current_segments']),'records',sum(r[0]=='W' for r in result),
          'pendingIDs',result[0][1],'nextSeek',env['seek'],flush=True)

def synthetic(source,dest):
    from whisper import timing
    from unittest.mock import patch
    check_source(source)
    rng=random.Random(907531)
    # Long gaps, zero-duration words, standalone/attached punctuation, thresholds,
    # odd seek offsets, empty spans, groups straddling cuts and uncommitted tails.
    pool=['語','短','!','。',' (',' ”','\\','?','日','  ','、「','（',' 。','…','A ','，','"', '']
    cases=[]
    for k in range(160):
        count=rng.randrange(1,12)
        sequence=[];raw=[];n=100;tick=0
        for j in range(count):
            word=rng.choice(pool);size=rng.choice([1,1,1,2,3])
            ids=list(range(n,n+size));n+=size
            dt=rng.choice([0,1,2,3,5,7,10,17,25,35,50,70,125])
            raw.append((word,ids,tick,tick+dt,(j+1)/(count+1)));sequence.extend(ids);tick+=dt
        # Split on *token* boundaries; raw word groups are intentionally not split.
        div=sorted(rng.sample(range(1,len(sequence)),min(len(sequence)-1,rng.randrange(0,4))))
        offsets=[0,*div,len(sequence)];segments=[];part_time=0
        for i,(start,end) in enumerate(zip(offsets,offsets[1:])):
            st=part_time;part_time=round((i+1)*max(1,tick)/max(1,len(offsets)-1));segments+=[TS+st,*sequence[start:end],TS+part_time]
        shape=k%6
        if shape==0: sample=[TS,*sequence,TS+tick]
        elif shape==1: sample=segments+[TS+part_time,399,398]
        elif shape==2: sample=segments
        elif shape==3: sample=list(sequence)
        elif shape==4: sample=[TS,*sequence]
        else: sample=[TS,*sequence,TS+max(0,tick-8),TS+max(0,tick-8),TS+max(0,tick-8),399]
        seek=rng.choice([0,1,17,123,1000,43210])
        last=rng.choice([0.,max(0.,seek/100.-.5),seek/100.])
        frames=min(3000,max(2,(tick+5)*2))
        cases.append((sample,seek,frames,last,raw))
    # Empty segment does not mean fabricated word timing; get_end fallback applies.
    cases.extend([([TS,TS],17,100,0.,[]),([],0,100,0.,[])])
    for k,(ids,seek,frames,last,raw) in enumerate(cases):
        env,code=slice_window(source,ids,seek,frames)
        inp=[('CASE',k,csv(ids),seek,frames,last)]
        inp.extend(('RAW',b64(t),csv(own),s,e,p) for t,own,s,e,p in raw)
        def aligned(model,tok,ids,mel,n,**kwargs):
            assert ids==[v for w in raw for v in w[1]]
            return [timing.WordTiming(t,own.copy(),np.float64(s)/50,np.float64(e)/50,p) for t,own,s,e,p in raw]
        with patch.object(timing,'find_alignment',aligned):
            out=expected(env,code,ids,frames,last,lambda ss:timing.add_word_timestamps(
                segments=ss,model=None,tokenizer=SimpleNamespace(eot=EOT),mel=None,num_frames=frames,last_speech_timestamp=last))
        rows(dest/'post-cases.tsv',inp+out,append=k>0)
    print('PINNED_SYNTHETIC_WORD_POST_ORACLE',len(cases),flush=True)
