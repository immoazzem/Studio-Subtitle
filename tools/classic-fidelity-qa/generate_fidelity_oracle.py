#!/usr/bin/env python3
"""Independent pinned FireRedVAD 0.0.2 + WhisperJAV v1.10.4 probability,
padding, grouping and *actual* WhisperPro contiguous PCM slice oracle.
No model inference in synthetic fixture generation, no protected media.
"""
import ast, enum, gzip, hashlib, logging, random, sys, types, zlib
from collections import deque
from dataclasses import dataclass,field
from pathlib import Path
from typing import Any,Dict,List,Tuple,Union,Optional
import numpy as np
import yaml
from pydantic import BaseModel,Field

PINS={'firered_backend.py':'77caaa18cd5ff7aadd2d64c8acaee7f32a10cae1',
      'ten.py':'4c564c773db2cbdff537b8c04c62286600e70242',
      'base.py':'352ce0e8da31847a603b3d6661323dfc0e699cca',
      'whisper_pro.py':'4152223cc5e5015dd51bb0b2b5744fc59efc5274',
      'firered_tool.yaml':'ed0e7fc605ab4b2f53521964499eea9b6913ba81',
      'legacy.py':'afb2d5c473209f6330037ed32e4259f24bd8c2d8',
      'openai_options.py':'74281d7a034149166ea3b9b3b9010d4732545688',
      'segmenter_presets.py':'5b5ba66643486e2008d3200deb210a1a9cd050af'}
def checked(path,blob):
    b=path.read_bytes()
    assert hashlib.sha1(b'blob '+str(len(b)).encode()+b'\0'+b).hexdigest()==blob,path
    return b
def exact(path,sha):
    b=path.read_bytes();assert hashlib.sha256(b).hexdigest()==sha,path;return b
def assignment(tree,name):
    return next(n for n in tree.body if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id==name for t in n.targets))
def top(tree,name):return next(n for n in tree.body if getattr(n,'name',None)==name)
def run(body,ns):exec(compile(ast.Module(body=body,type_ignores=[]),'pinned upstream source','exec'),ns)
def load(up,package):
    trees={}
    for name,sha in PINS.items():
        raw=checked(up/name,sha)
        if name.endswith('.py'):trees[name]=ast.parse(raw)
    core=package/'fireredvad'/'core'
    const=ast.parse(exact(core/'constants.py','606264135225c00e8c27f189742f82d60744b646637d161c0b3c67090f32364a'))
    post=ast.parse(exact(core/'vad_postprocessor.py','a36e9b33f2b21706519631776bcd8d7369b2ea871610dfd60383a829b632b539'))
    ns=dict(enum=enum,np=np,deque=deque,logging=logging,logger=logging.getLogger('fidelity-qa'),
        List=List,Tuple=Tuple,Dict=Dict,Optional=Optional,Any=Any,Union=Union,dataclass=dataclass,field=field,Path=Path,
        BaseModel=BaseModel,Field=Field,ASRComponent=object,register_asr=lambda c:c)
    run([n for n in const.body if isinstance(n,ast.Assign)],ns)
    run([top(post,'VadState'),top(post,'VadPostprocessor')],ns)
    run([top(trees['base.py'],'SpeechSegment'),top(trees['base.py'],'SegmentationResult')],ns)
    run([top(trees['ten.py'],n) for n in ('group_segments','join_short_groups','_group_by_gap_and_length')],ns)
    cls=top(trees['firered_backend.py'],'FireRedVadSpeechSegmenter')
    cls.body=[n for n in cls.body if getattr(n,'name',None) in ('_segment_confidence','_apply_padding','_to_speech_segments')]
    ns['_FRAME_MS']=10
    run([cls],ns)
    pro=top(trees['whisper_pro.py'],'WhisperProASR')
    method=next(n for n in pro.body if getattr(n,'name',None)=='_transcribe_vad_group')
    run([method],ns)
    run([assignment(trees['legacy.py'],'LEGACY_PIPELINES')],ns)
    run([assignment(trees['segmenter_presets.py'],name) for name in ('FIDELITY_DEFAULT_SEGMENTER','DEFAULT_SCENE_DETECTOR')],ns)
    run([top(trees['openai_options.py'],n) for n in ('OpenAIWhisperOptions','OpenAIWhisperASR')],ns)
    tool=yaml.safe_load((up/'firered_tool.yaml').read_bytes())
    assert ns['LEGACY_PIPELINES']['fidelity']['asr']=='openai_whisper' and ns['FIDELITY_DEFAULT_SEGMENTER']=='firered-vad'
    assert ns['DEFAULT_SCENE_DETECTOR']=='semantic'
    return ns,tool

def profile(ns,tool,label):
    return {**tool['spec'],**tool['presets'][label.lower()]}

def profile_row(ns,tool,label):
    v=profile(ns,tool,label)
    scene=ns['LEGACY_PIPELINES']['fidelity']['scene_overrides']['semantic']
    engine=ns['OpenAIWhisperASR'];p=engine.presets[label.lower()].model_dump()
    assert engine.model_id=='large-v2' and engine.name=='openai_whisper'
    assert p['temperature']==[0.] and p['language']=='ja' and p['task']=='transcribe'
    assert p['max_initial_timestamp']==0 and not p['drop_nonverbal_vocals']
    assert not v['use_gpu'] and v['min_group_duration_s']==0
    return '\t'.join(map(str,['P',label,scene['scene_detection.min_duration'],scene['scene_detection.max_duration'],
        v['threshold'],v['smooth_window_size'],v['min_speech_duration_ms']//10,v['min_silence_duration_ms']//10,
        v['max_speech_duration_s']*100,v['start_pad_ms'],v['end_pad_ms'],v['chunk_threshold_s'],v['max_group_duration_s'],
        engine.model_id,engine.name,ns['FIDELITY_DEFAULT_SEGMENTER'],p['beam_size'],p['best_of'],p['patience'],
        p['compression_ratio_threshold'],p['logprob_threshold'],p['no_speech_threshold'],p['logprob_margin'],
        int(p['condition_on_previous_text']),int(p['word_timestamps']),int(p['fp16']),int(p['post_model_filter_enabled'])]))

def actual_post(ns,tool,label,pcm,probs):
    v=profile(ns,tool,label)
    p=ns['VadPostprocessor'](v['smooth_window_size'],v['threshold'],v['min_speech_duration_ms']//10,
        v['max_speech_duration_s']*100,v['min_silence_duration_ms']//10,v['min_silence_duration_ms']//10,0)
    # DetectModel emits float32, .tolist converts those exact values to Python floats.
    probs=np.asarray(probs,dtype=np.float32)
    decisions=p.process(probs.tolist())
    raw=p.decision_to_segment(decisions,len(pcm)/16000.)
    backend=ns['FireRedVadSpeechSegmenter']()
    backend.start_pad_ms=v['start_pad_ms'];backend.end_pad_ms=v['end_pad_ms']
    source_raw=[dict(start=a,end=b,confidence=backend._segment_confidence(probs,a,b)) for a,b in raw if b>a]
    padded=backend._apply_padding(source_raw,len(pcm)/16000.)
    segments=backend._to_speech_segments(padded)
    groups=ns['group_segments'](segments,v['max_group_duration_s'],v['chunk_threshold_s'],v['min_group_duration_s'])
    result=ns['SegmentationResult'](segments,groups,'firered-vad',len(pcm)/16000.,{})
    legacy=result.to_legacy_format()
    out=[]
    class Capture:
        def _prepare_whisper_params(self):return {'model':'large-v2-contract-only'}
        def _run_whisper_with_fallback(self,chunk,params):
            self.captured=chunk.copy();return None
    for group,lg in zip(groups,legacy,strict=True):
        cap=Capture()
        assert ns['_transcribe_vad_group'](cap,pcm,16000,lg)==[]
        a,b=lg[0]['start_sec'],lg[-1]['end_sec']
        begin,end=int(a*16000),min(len(pcm),int(b*16000))
        assert np.array_equal(cap.captured,pcm[begin:end])
        out.append((group,a,b,begin,end,cap.captured))
    return decisions,raw,segments,out

def compress(p):
    out=[];last=None;count=0
    for x in p:
        x=float(x)
        if x!=last:
            if count:out.append(f'{count}:{repr(last)}')
            last=x;count=1
        else:count+=1
    if count:out.append(f'{count}:{repr(last)}')
    return ';'.join(out)
def row(ns,tool,label,name,pcm,probs):
    d,raw,seg,groups=actual_post(ns,tool,label,pcm,probs)
    rawtxt=';'.join(f'{a},{b}' for a,b in raw) or '-'
    segtxt=';'.join(','.join(map(str,(s.start_sec,s.end_sec,s.start_sample,s.end_sample,s.metadata['raw_start'],s.metadata['raw_end'],s.confidence))) for s in seg) or '-'
    grptxt=';'.join(','.join(['.'.join(str(seg.index(s)) for s in g),str(a),str(b),str(first),str(last),f'{zlib.crc32(c.astype("<f4").tobytes()):08x}']) for g,a,b,first,last,c in groups) or '-'
    return '\t'.join(['C',name,label,str(len(pcm)),compress(np.asarray(probs,dtype=np.float32)),''.join(map(str,d)),rawtxt,segtxt,grptxt])

def synthetic(ns,tool,out):
    lines=['# pinned Fidelity profile / synthetic FireRed decision and exact WhisperPro source PCM group oracle']
    for label in ('CONSERVATIVE','BALANCED','AGGRESSIVE'):
        lines.append(profile_row(ns,tool,label));v=profile(ns,tool,label);m=v['min_speech_duration_ms']//10
        rng=random.Random(45332)
        for i in range(40):
            if i==0:p=[0.]*100
            elif i==1:p=[.99]*1600
            elif i==2:p=[0.]*10+[1.]*(m)+[0.]*100
            elif i==3:p=[0.]*10+[1.]*(m+6)+[0.]*(m-1)+[1.]*(m+10)+[0.]*50
            elif i==4:p=[.1,.2,.3,.4,.5,.6,.7,.8,.9,1.]*150
            elif i==5:p=[0.]*4+[1.]*35+[0.]*98+[1.]*40+[0.]*4+[1.]*100
            elif i==6:p=[v['threshold']]*160
            elif i==7:p=[.5,1.,0.,1.,0.]*180
            elif i==8:p=[1.]*720+[0.4]*3+[1.]*50+[0.]*100+[1.]*330
            elif i==9:p=[1.]*2
            elif i==10:p=[.2,.4,.6,.8,0.]*150
            else:
                p=[]
                while len(p)<300+i*25:
                    p.extend([rng.choice([0.,.02,.1,.2,.3,.4,.5,.6,.75,.9,1.])]*rng.randint(1,75))
            n=400+(len(p)-1)*160+rng.randrange(160)
            pcm=((np.arange(n,dtype=np.int64)%4096-2048)/4096).astype(np.float32)
            lines.append(row(ns,tool,label,f'{label.lower()}-{i}',pcm,p))
    out.write_bytes(gzip.compress(('\n'.join(lines)+'\n').encode(),mtime=0))
    print('Fidelity pinned profiles + FireRed probability cases:',len(lines)-4)

if __name__=='__main__':
    ns,tool=load(Path(sys.argv[1]),Path(sys.argv[2]));synthetic(ns,tool,Path(sys.argv[3]))
