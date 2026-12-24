#!/usr/bin/env python3
"""Actual pinned Semantic + Faster first ONNX VAD, licensed neutral speech only.
Usage: python real_fast_reference.py UPSTREAM_DIR VAD.py SILERO.onnx NEUTRAL.f32 OUTPUT
Uses exact existing CC-BY 4.0 Google FLEURS Japanese 9s fixture (repo commit
01dd5115...), may repeat existing speech/insert silence for scene reset checks.
No ASR model or transcription, no protected music.
"""
import ast,hashlib,importlib.util,json,logging,sys,zlib
from dataclasses import dataclass
from pathlib import Path
from types import SimpleNamespace
from typing import Dict,List,Optional,Tuple
import numpy as np
import soundfile as sf
root,vad,model,fixture,out=map(Path,sys.argv[1:])
assert hashlib.sha256(fixture.read_bytes()).hexdigest()=='826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd'
assert hashlib.sha256(model.read_bytes()).hexdigest()=='914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9'
assert hashlib.sha256(vad.read_bytes()).hexdigest()=='cf788bf47ae41f117020338e4d2a2f041640ae8f6d75cf528c53a6536d55eaeb'
def pinned(name,sha):
    path=root/name;raw=path.read_bytes()
    assert hashlib.sha1(b'blob '+str(len(raw)).encode()+b'\0'+raw).hexdigest()==sha
    return path
vendor=pinned('semantic_audio_clustering.py','2249ade7e0c85154203aef5e375dceb4ce33313e')
adapter=pinned('semantic_adapter.py','a35c456b142a6995525d5c715b3407a77b56edfb')
spec=importlib.util.spec_from_file_location('pinned_semantic',vendor);sem=importlib.util.module_from_spec(spec)
sys.modules[spec.name]=sem;spec.loader.exec_module(sem)
ex=next(n for n in ast.walk(ast.parse(adapter.read_bytes())) if isinstance(n,ast.FunctionDef) and n.name=='_transform_and_split')
ns=dict(Path=Path,List=List,Tuple=Tuple,np=np,sf=sf,logger=logging.getLogger('qa'))
exec(compile(ast.Module(body=[ex],type_ignores=[]),'pinned adapter','exec'),ns)
tree=ast.parse(vad.read_bytes());keep={'VadOptions','get_speech_timestamps','collect_chunks','SileroVADModel'}
tree.body=[n for n in tree.body if getattr(n,'name','') in keep]
vns=dict(np=np,dataclass=dataclass,Dict=Dict,List=List,Optional=Optional,Tuple=Tuple)
exec(compile(tree,'pinned VAD','exec'),vns)
detector=vns['SileroVADModel'](str(model));vns['get_vad_model']=lambda:detector

speech=np.fromfile(fixture,dtype='<f4')
def repeat(count,gap):
    seq=[]
    for i in range(count):
        seq.append(speech)
        if i+1<count:seq.append(np.zeros(int(gap*16000),np.float32))
    return np.concatenate(seq)
cases=[('balanced-single','balanced',20.,420.,speech),
       ('aggressive-repeated','aggressive',10.,180.,repeat(3,3.)),
       ('conservative-long','conservative',30.,420.,repeat(6,3.)),
       ('aggressive-long-silence','aggressive',10.,180.,np.concatenate([repeat(2,0.),np.zeros(30*16000,np.float32),repeat(2,0.)]))]
out.mkdir(parents=True,exist_ok=True)
for label,sens,minimum,maximum,data in cases:
    work=out/label;work.mkdir(exist_ok=True)
    wav=work/'source.wav';meta=work/'semantic.json'
    sf.write(wav,data,16000,subtype='PCM_16')
    data,sr=sf.read(wav,dtype='float32');assert sr==16000
    data.astype('<f4').tofile(work/'source.f32')
    config=sem.SegmentationConfig(min_duration=minimum,max_duration=maximum,snap_window=6.,clustering_threshold=22.,sample_rate=16000)
    sem.process_movie_v7(str(wav),str(meta),config=config)
    metadata=json.loads(meta.read_text())
    obj=SimpleNamespace(config=SimpleNamespace(preserve_original_sr=True,sample_rate=16000),semantic_metadata=metadata,scenes_detected=[],progress_callback=None)
    scenes=ns['_transform_and_split'](obj,wav,work/'scenes',label)
    rows=[]
    for i,(path,start,end,_) in enumerate(scenes):
        pcm,sr=sf.read(path,dtype='float32');assert sr==16000
        first=max(0,int(start*16000));last=min(len(data),int(end*16000))
        assert np.array_equal(pcm,data[first:last])
        spans=vns['get_speech_timestamps'](pcm,vns['VadOptions'](max_speech_duration_s=30,min_silence_duration_ms=160))
        chunks,infos=vns['collect_chunks'](pcm,spans,max_duration=30)
        wins=[f"{round(info['offset']*16000)}:{len(c)}:{zlib.crc32(c.astype('<f4',copy=False).tobytes()):08x}" for c,info in zip(chunks,infos) if len(c)]
        rows.append(f"{i}|{start}|{end}|{first}|{last}|{','.join(wins) or '-'}")
    (work/'expected.tsv').write_text('\n'.join(rows)+'\n')
    print(f'REFERENCE {label} source={len(data)} scenes={len(rows)}')
    print('\n'.join(rows))
