#!/usr/bin/env python3
"""Fast scene/decoder-input oracle from exact pinned WhisperJAV and Faster-Whisper.
Usage: python generate_fast_oracle.py SOURCE_DIR PINNED_VAD.py DEST.tsv
Only configuration, actual vendored Segment.to_dict and actual semantic adapter
scene extraction are executed. Audio here is purely numeric test PCM; VAD receives
synthetic probability streams (model inference is a separate QA gate).
"""
import ast, hashlib, itertools, random, sys, tempfile, zlib
from dataclasses import dataclass
from enum import Enum
from pathlib import Path
from typing import *
from types import SimpleNamespace
import numpy as np
from pydantic import BaseModel, Field

root, vad, dest = map(Path,sys.argv[1:])
paths={
 'scene_detection.py':'de653933622af2fdfcd7dbd8f820ff900f3a7980',
 'stable_ts.py':'8b6896bb5a7fc3511a057dd8d415157667c305d6',
 'legacy.py':'afb2d5c473209f6330037ed32e4259f24bd8c2d8',
 'semantic_audio_clustering.py':'2249ade7e0c85154203aef5e375dceb4ce33313e',
 'segmenter_presets.py':'5b5ba66643486e2008d3200deb210a1a9cd050af',
 'main.py':'25dc82bba353c6ff3fae33a54fc7fbe0ed10685b',
 'fast_pipeline.py':'f15461516f6d447af48326b34ab7be7be91d374f',
 'semantic_adapter.py':'a35c456b142a6995525d5c715b3407a77b56edfb',
 'stable_ts_asr.py':'d0331682439a6310fefa59009a7a4c933cd81afd',
}
def read(name):
    raw=(root/name).read_bytes()
    assert hashlib.sha1(b"blob "+str(len(raw)).encode()+b"\0"+raw).hexdigest()==paths[name],name
    return ast.parse(raw)
def classes(name,wanted,ns):
    tree=read(name);tree.body=[v for v in tree.body if getattr(v,'name','') in wanted]
    assert {v.name for v in tree.body}==set(wanted)
    exec(compile(tree,name,'exec'),ns)
def assigned(name,var):
    for n in read(name).body:
        if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id==var for t in n.targets):
            return ast.literal_eval(n.value)
    raise ValueError(var)
def kw(call,key):
    return next(k.value for k in call.keywords if k.arg==key)
def calls(name,funcname):
    return [n for n in ast.walk(read(name)) if isinstance(n,ast.Call) and ((isinstance(n.func,ast.Name) and n.func.id==funcname) or (isinstance(n.func,ast.Attribute) and n.func.attr==funcname))]
def config_scope():
    return dict(BaseModel=BaseModel,Field=Field,Any=Any,Callable=Callable,List=List,Optional=Optional,Union=Union,
        ASRComponent=object,FeatureComponent=object,register_asr=lambda c:c,register_feature=lambda c:c)
a=config_scope();classes('scene_detection.py',{'SemanticSceneDetectionOptions','SemanticSceneDetection'},a)
b=config_scope();classes('stable_ts.py',{'StableTSOptions','StableTSASR'},b)
legacy=assigned('legacy.py','LEGACY_PIPELINES')
assert legacy['fast']['asr']=='stable_ts' and legacy['fast']['vad']=='none'
assert 'scene_overrides' not in legacy['fast'] and legacy['faster']['features']==[]
assert legacy['balanced']['scene_overrides']['semantic']==legacy['fidelity']['scene_overrides']['semantic']
assert assigned('segmenter_presets.py','DEFAULT_SCENE_DETECTOR')=='semantic'
assert assigned('segmenter_presets.py','FIDELITY_DEFAULT_SEGMENTER')=='firered-vad'
default=next(ast.literal_eval(kw(n,'default')) for n in calls('main.py','add_argument') if n.args and isinstance(n.args[0],ast.Constant) and n.args[0].value=='--sensitivity')
assert default=='aggressive'
asr=calls('fast_pipeline.py','StableTSASR')
assert len(asr)==1 and ast.literal_eval(kw(asr[0],'turbo_mode')) is True
stable_prepare=next(n for n in ast.walk(read('stable_ts_asr.py')) if isinstance(n,ast.FunctionDef) and n.name=='_prepare_transcribe_parameters')
assert any(isinstance(n,ast.Assign) and isinstance(n.value,ast.Constant) and n.value.value==8 and any(isinstance(t,ast.Subscript) and isinstance(t.slice,ast.Constant) and t.slice.value=='batch_size' for t in n.targets) for n in ast.walk(stable_prepare))
rows=['# P|sensitivity|cli-default|scene min|max|snap|cluster|model|beam|patience|suppress_blank|silence_threshold|batch|best_of|temperature|compression_ratio|logprob|margin|no_speech|condition_previous|suppress_tokens|word_timestamps|vad|regroup|language|task']
for name,s in a['SemanticSceneDetection'].presets.items():
    t=b['StableTSASR'].presets[name]
    rows.append('|'.join(map(str,['P',name,int(name==default),s.min_duration,s.max_duration,s.snap_window,
      s.clustering_threshold,b['StableTSASR'].model_id,t.beam_size,t.patience,int(t.suppress_blank),t.vad_threshold,8,
      t.best_of,','.join(map(str,t.temperature)),t.compression_ratio_threshold,t.logprob_threshold,t.logprob_margin,
      t.no_speech_threshold,int(t.condition_on_previous_text),'default' if t.suppress_tokens is None else 'empty',
      int(t.word_timestamps),int(t.vad),int(t.regroup),t.language,t.task])))
# Exact vendored timestamp serialisation and actual desktop scene slicing method.
ns=dict(dataclass=dataclass,Enum=Enum);classes('semantic_audio_clustering.py',{'SceneType','Segment'},ns)
adapter=next(n for n in ast.walk(read('semantic_adapter.py')) if isinstance(n,ast.FunctionDef) and n.name=='_transform_and_split')
adapter.decorator_list=[]
import logging
scope=dict(Path=Path,List=List,Tuple=Tuple,np=np,logger=logging.getLogger('qa'))
exec(compile(ast.Module(body=[adapter],type_ignores=[]),'semantic_adapter.py','exec'),scope)
raw=vad.read_bytes()
assert hashlib.sha256(raw).hexdigest()=='cf788bf47ae41f117020338e4d2a2f041640ae8f6d75cf528c53a6536d55eaeb'
tree=ast.parse(raw);keep={'VadOptions','get_speech_timestamps','collect_chunks'}
tree.body=[v for v in tree.body if getattr(v,'name','') in keep]
vns=dict(np=np,dataclass=dataclass,Dict=Dict,List=List,Optional=Optional,Tuple=Tuple)
exec(compile(tree,'vad.py','exec'),vns)
rng=random.Random(90129)
rows.append('# C|name|total samples|raw scenes: start,end,start-pad,end-pad per scene|exact adapter offset,end,start-sample,end-sample|scene probability runs|per-scene windows offset:samples:crc32')
# Cases include deliberate half-millisecond ties, overlapping padded scene
# extraction, and a final pad extending beyond the actual decoded source.
with tempfile.TemporaryDirectory() as tmp:
    for case in range(24):
        total=(640000 if case==0 else 1200000 if case==1 else rng.randrange(1000,1920001))
        duration=total/16000
        if case==0: cuts=[0.,10.0005,20.0025,duration]
        elif case==1: cuts=[0.,32.0005,40.0005,duration]
        else: cuts=[0.]+sorted([duration*rng.uniform(.2,.8) for _ in range(case%3)])+[duration]
        data=((np.arange(total,dtype=np.int64)%4096-2048)/4096.).astype(np.float32)
        scenes=[];metadata=[]
        for i,(st,en) in enumerate(zip(cuts,cuts[1:])):
            sp=0. if i==0 else rng.choice([.05,.1,.35]);ep=rng.choice([.05,.1,.35])
            scenes.append((st,en,sp,ep));metadata.append(ns['Segment'](st,en,next(iter(ns['SceneType'])),.5,-40.,sp,ep).to_dict())
        writes=[]
        scope['sf']=SimpleNamespace(read=lambda *args,**kwargs:(data,16000),write=lambda path,a,rate,subtype:writes.append(a.copy()))
        obj=SimpleNamespace(config=SimpleNamespace(preserve_original_sr=True,sample_rate=16000),semantic_metadata={'segments':metadata},scenes_detected=[],progress_callback=None)
        got=scope['_transform_and_split'](obj,Path('unused.wav'),Path(tmp),f'case{case}')
        assert len(got)==len(scenes)==len(writes)
        exact=[];probs_rows=[];windows=[]
        for i,((_,st,en,_),wave) in enumerate(zip(got,writes)):
            first=max(0,int(st*16000));last=min(total,int(en*16000))
            assert np.array_equal(wave,data[first:last])
            exact.append(','.join(map(str,(st,en,first,last))))
            n=len(wave)//512+1
            if (case+i)%4==0: probs=[0.]*n
            elif (case+i)%4==1: probs=[1.]*n
            else:
                probs=[]
                while len(probs)<n: probs.extend([rng.choice([0.,.1,.35,.49,.5,.9,1.])]*rng.randint(1,60))
                probs=probs[:n]
            vns['get_vad_model']=lambda:(lambda audio:np.asarray(probs,dtype=np.float32))
            spans=vns['get_speech_timestamps'](wave,vns['VadOptions'](max_speech_duration_s=30,min_silence_duration_ms=160))
            chunks,meta=vns['collect_chunks'](wave,spans,max_duration=30)
            probs_rows.append(','.join(f'{sum(1 for _ in run)}:{value:g}' for value,run in itertools.groupby(probs)))
            ws=[f"{round(info['offset']*16000)}:{len(chunk)}:{zlib.crc32(chunk.astype('<f4',copy=False).tobytes()):08x}" for chunk,info in zip(chunks,meta) if len(chunk)]
            windows.append(','.join(ws) or '-')
        rows.append('|'.join(['C',f'case-{case:02}',str(total),';'.join(','.join(map(str,s)) for s in scenes),';'.join(exact),';'.join(probs_rows),';'.join(windows)]))
dest.write_text('\n'.join(rows)+'\n',encoding='ascii')
print(f'Generated 3 profiles, 24 independent adapter/decoder input cases')
