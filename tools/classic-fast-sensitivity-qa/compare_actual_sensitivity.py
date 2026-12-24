#!/usr/bin/env python3
"""Actual cached-model comparison for pinned Classic Fast/Faster sensitivities.
No download/fallback, no generated or reconstructed user media, no SRT output.
Every native run finishes/closes before the independent Python model loads.
"""
import ast,hashlib,importlib.util,itertools,json,os,struct,subprocess,sys,zlib
from dataclasses import dataclass
from math import ceil
from pathlib import Path
from typing import *
from types import SimpleNamespace
import ctranslate2
import numpy as np
from derive_sensitivity import derive

native,model,neutral,distinct,up,vad_model=map(Path,sys.argv[1:])
native=native.resolve();model=model.resolve();up=up.resolve()
assert ctranslate2.__version__=='4.8.3'
assert hashlib.sha256(neutral.read_bytes()).hexdigest()=='826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd'
assert hashlib.sha256(distinct.read_bytes()).hexdigest()=='8bbe00f0d69a3996e6e7034c5949baf76c446af4c084e5c8bbb855c7d902b329'
assert hashlib.sha256(vad_model.read_bytes()).hexdigest()=='914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9'
assert hashlib.sha256((up/'vad.py').read_bytes()).hexdigest()=='cf788bf47ae41f117020338e4d2a2f041640ae8f6d75cf528c53a6536d55eaeb'
tokenizer,ns,profiles=derive(up,model/'tokenizer.json')
def crc(x):return f"{zlib.crc32(x.astype('<f4',copy=False).tobytes()):08x}"
vad=ast.parse((up/'vad.py').read_bytes())
keep={'VadOptions','get_speech_timestamps','collect_chunks','SileroVADModel'}
vad.body=[n for n in vad.body if getattr(n,'name','') in keep]
vns=dict(np=np,dataclass=dataclass,Dict=Dict,List=List,Optional=Optional,Tuple=Tuple)
exec(compile(vad,'pinned faster-whisper VAD','exec'),vns)
detector=vns['SileroVADModel'](str(vad_model));vns['get_vad_model']=lambda:detector
def pack(pcm):
    spans=vns['get_speech_timestamps'](pcm,vns['VadOptions'](max_speech_duration_s=30,min_silence_duration_ms=160))
    chunks,meta=vns['collect_chunks'](pcm,spans,max_duration=30)
    return [x for x in chunks if len(x)]

speech=np.fromfile(neutral,dtype='<f4')
# Same earlier independently verified Faster two-window stress input.
original=np.concatenate([part for i in range(6) for part in (speech,np.zeros(5000+i*1900 if i<5 else 0,dtype=np.float32))])
repeated=pack(original)
assert [len(x) for x in repeated]==[465920,292832] and [crc(x) for x in repeated]==['83c99f96','79de648b']
different=pack(np.fromfile(distinct,dtype='<f4'))
assert 1<=len(different)<=8
# Exact previously verified Fast Semantic three-scene stress source. The 66s
# PCM16 checkpoint equals the real vendor+native input proof, not a new guess.
src=np.concatenate([speech,speech,np.zeros(30*16000,np.float32),speech,speech])
src=(np.floor(np.clip(src,-1.,1.-1./32768.)*32768.)/32768.).astype('<f4')
assert hashlib.sha256(src.tobytes()).hexdigest()=='a896ff28f8f8595f1fadd6fc9022d2abfcefab30e8725a6239e7080cc5c7fd0a'
# Full independently verified Semantic path rounds, overlaps and slices these:
# scene 0 0.000..18.974, scene 1 18.274..47.968, scene 2 47.554..66.050.
scene0,scene1,scene2=[pack(src[a:b]) for a,b in ((0,303584),(292384,767488),(760864,1056000))]
assert len(scene1)==0 and len(scene0)==len(scene2)==1
assert len(scene0[0])==255488 and crc(scene0[0])=='0779f838'
assert len(scene2[0])==248800 and crc(scene2[0])=='229d9b8c'
cases=[('faster-repeated',repeated,['balanced','conservative','aggressive']),
       ('faster-distinct',different,['conservative','aggressive']),
       ('fast-semantic-scene-0',scene0,['aggressive']),
       ('fast-semantic-scene-2',scene2,['aggressive'])]
print('FAST independent scene reset: middle scene contains zero decoder windows; no ASR call',flush=True)

# Do not overlap two loaded ASR models. Each native subprocess is completed first.
records=[]
for label,packed,sensitivities in cases:
    assert packed and len(packed)<=8 and all(0<len(x)<=480000 for x in packed)
    paths=[]
    for i,x in enumerate(packed):
        f=Path(f'{label}-{i}.f32').resolve();x.astype('<f4').tofile(f);paths.append(f)
    print('PACKED',label,[(len(x),crc(x)) for x in packed],flush=True)
    for profile in sensitivities:
        pkt=Path(f'{label}-{profile}.fst1').resolve()
        p=subprocess.run([str(native),str(model),profile,*map(str,paths)],capture_output=True,text=True,
            timeout=900,env={**os.environ,'STUDIO_FASTER_PACKET':str(pkt)})
        if p.returncode:
            print('NATIVE_FAILURE',label,profile,p.stderr,flush=True)
            raise RuntimeError(f'native {label} {profile} failed closed; no replacement profile')
        rows=[json.loads(l) for l in p.stdout.splitlines() if l.startswith('{')]
        assert len(rows)==len(packed)
        raw=pkt.read_bytes()
        assert struct.unpack_from('<IIII',raw)==(0x31545346,len(raw),len(rows),0)
        records.append((label,profile,packed,rows,len(raw)))
        print('NATIVE COMPLETE',label,profile,'FST1 bytes',len(raw),'generated IDs',sum(len(n['tokens']) for n in rows),flush=True)

# Actual pinned Python generator and forward/DTW path, independent of native output.
ft_path=up/'feature_extractor.py'
assert hashlib.sha256(ft_path.read_bytes()).hexdigest()=='e403966dbc592a53695eea2aea24fa60bab50ef6755e0076b311f907be7a397c'
spec=importlib.util.spec_from_file_location('pinned_features',ft_path);ft=importlib.util.module_from_spec(spec);spec.loader.exec_module(ft)
tree=ast.parse((up/'transcribe.py').read_bytes())
def top(name):return next(n for n in tree.body if getattr(n,'name','')==name)
def member(cls,name):return next(n for n in top(cls).body if getattr(n,'name','')==name)
body=[top('merge_punctuations'),top('get_compression_ratio'),member('WhisperModel','_split_segments_by_timestamps'),
      member('WhisperModel','find_alignment'),member('WhisperModel','add_word_timestamps'),member('BatchedInferencePipeline','forward')]
ns.update(np=np,zlib=zlib,itertools=itertools,ceil=ceil,ctranslate2=ctranslate2)
# Use original functions; typing annotation scope supplied by derive().
exec(compile(ast.Module(body=body,type_ignores=[]),'pinned upstream alignment','exec'),ns)
engine=ctranslate2.models.Whisper(str(model),device='cpu',compute_type='int8_float32',intra_threads=4,inter_threads=1)
assert engine.compute_type=='int8_float32'
cap={}
class Capture:
    def generate(self,*args,**kwargs):
        cap['prompts']=args[1];cap['options']=kwargs
        result=engine.generate(*args,**kwargs);cap['scores']=[r.scores[0] for r in result]
        return result
    def align(self,*args,**kwargs):
        result=engine.align(*args,**kwargs)
        cap['path']=[[list(x) for x in r.alignments] for r in result]
        cap['probs']=[r.text_token_probs for r in result]
        return result
class Model:
    max_length=448
    frames_per_second=100
    time_precision=.02
    input_stride=2
    tokens_per_second=50
    def __init__(self):self.model=Capture()
    get_prompt=ns['get_prompt']
    _split_segments_by_timestamps=ns['_split_segments_by_timestamps']
    find_alignment=ns['find_alignment']
    add_word_timestamps=ns['add_word_timestamps']
    def encode(self,features):return engine.encode(ctranslate2.StorageView.from_array(features),to_cpu=False)
class Batched:
    def __init__(self):self.model=Model();self.last_speech_timestamp=0.
    def generate_segment_batched(self,*args,**kwargs):
        encoded,rows=ns['generate_segment_batched'](self,*args,**kwargs)
        cap['rows']=rows
        return encoded,rows
    forward=ns['forward']
extract=ft.FeatureExtractor(feature_size=80)
total_windows=total_ids=total_pairs=0
for label,profile,packed,native_rows,wire_bytes in records:
    options=profiles[profile]
    assert options.condition_on_previous_text is False
    feats=[];meta=[];offset=0
    for x in packed:
        f=extract(x)[...,:-1];feats.append(np.pad(f,((0,0),(0,3000-f.shape[-1]))))
        meta.append(dict(offset=offset/16000.,duration=len(x)/16000.))
        offset+=len(x)
    features=np.stack(feats).astype('float32')
    cap.clear();batch=Batched()
    reference=batch.forward(features,tokenizer,meta,options)
    assert len(reference)==len(native_rows)==len(cap['rows'])==len(cap['path'])
    assert cap['prompts']==[[50258,50266,50359]]*len(native_rows)
    kwargs=cap['options']
    assert kwargs['beam_size']==options.beam_size and kwargs['patience']==options.patience
    assert kwargs['suppress_blank']==options.suppress_blank and list(kwargs['suppress_tokens'])==list(options.suppress_tokens)
    assert 'condition_on_previous_text' not in kwargs and 'max_initial_timestamp_index' not in kwargs
    ids=pairs=0
    for i,(n,r,forward,m,x) in enumerate(zip(native_rows,cap['rows'],reference,meta,packed)):
        assert n['offset']==round(m['offset']*16000) and n['samples']==len(x)
        assert n['tokens']==r['tokens'],(label,profile,i,'generated IDs differ',n['tokens'],r['tokens'])
        assert not n['capped']
        np.testing.assert_allclose([n['score'],n['avg_logprob'],n['no_speech_prob']],
            [cap['scores'][i],r['avg_logprob'],r['no_speech_prob']],atol=1e-4,rtol=0)
        frames=ceil(m['duration'])*100
        assert n['frames']==frames and n['seek']==int(m['offset']*100)
        plan,_,_=batch.model._split_segments_by_timestamps(tokenizer,r['tokens'],m['offset'],frames,m['duration'],0)
        assert len(plan)==len(n['segments'])==len(forward)
        for a,b in zip(n['segments'],plan):
            assert a['tokens']==b['tokens']
            np.testing.assert_allclose([a['start'],a['end']],[b['start'],b['end']],atol=1e-12,rtol=0)
        assert n['text']==[x for s in plan for x in s['tokens'] if x<tokenizer.eot]
        remaining=r['tokens'][sum(len(s['tokens']) for s in plan):]
        assert n['deferred_text']==[x for x in remaining if x<tokenizer.eot]
        assert n['path']==cap['path'][i],(label,profile,i,'DTW path differs')
        np.testing.assert_allclose(n['probabilities'],cap['probs'][i],atol=1e-7,rtol=0)
        ids+=len(n['tokens']);pairs+=len(n['path'])
    assert ids>0
    print('EXACT ACTUAL SENSITIVITY',label,profile,'windows',len(native_rows),'IDs',ids,'DTW pairs',pairs,'FST1 bytes',wire_bytes,flush=True)
    total_windows+=len(native_rows);total_ids+=ids;total_pairs+=pairs
print('ALL_ACTUAL_NATIVE_SENSITIVITIES_EXACT',len(records),'independent batches',total_windows,'windows',total_ids,'IDs',total_pairs,'DTW pairs',flush=True)
