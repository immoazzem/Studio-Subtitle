#!/usr/bin/env python3
"""Export exact official 0.0.2 Apache-2.0 offline model in temporary QA.
Compare actual Torch with an independent ONNX CPU runtime; emit genuine source
features/probabilities and semantic/padding/group fixtures for native Java ORT.
No large-v2 ASR model or user media is accessed, no weights are bundled.
"""
import argparse,ast,hashlib,importlib.util,logging,os,sys,types
from pathlib import Path
from typing import List,Tuple
import numpy as np
import onnx,onnxruntime as ort,torch,soundfile as sf,kaldi_native_fbank as knf
from generate_fidelity_oracle import load,row,checked,exact

up,package,model_dir,neutral,work=map(Path,sys.argv[1:])
work.mkdir(parents=True,exist_ok=True)
assert np.__version__=='2.5.2'
assert torch.__version__=='2.11.0+cpu'
assert onnx.__version__=='1.20.1' and ort.__version__=='1.32.0'
exact(model_dir/'model.pth.tar','63f4fb1b00a6b8607c118dd48efc18d5e40d67d99b7bf9aa7a8d61540cf23d71')
exact(model_dir/'cmvn.ark','c87f6f13edf0f0ec7535ddfc9cc3387d9268cb234b70182d566c5e2edf3ca473')
exact(neutral,'826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd')
# Actual official package from verified wheel, not a rewritten model or frontend.
sys.path.insert(0,str(package.resolve()))
core=package/'fireredvad'/'core'
exact(core/'audio_feat.py','4c156976a7f3ffe26ec669022516028fd59978c685922a5a26ccf4fe72307960')
exact(core/'detect_model.py','abb6521b712c6204351d57e1829dd0a25e0c61314b11c23859b5b508cb326f9e')
from fireredvad.core.audio_feat import AudioFeat
from fireredvad.core.detect_model import DetectModel
torch.set_num_threads(1);torch.set_num_interop_threads(1)
# Official archive only permits Namespace plus PyTorch tensor built-ins. Safe
# weights_only path deliberately avoids producer's general pickle loader.
with torch.serialization.safe_globals([argparse.Namespace]):
    payload=torch.load(model_dir/'model.pth.tar',map_location='cpu',weights_only=True)
args=payload['args'];model=DetectModel(args);model.load_state_dict(payload['model_state_dict'],strict=True);model.eval()
assert args.idim==80 and args.odim==1 and args.N2>0
print('Official offline DFSMN dimensions:',vars(args),flush=True)
feat=AudioFeat(str(model_dir/'cmvn.ark'))
class Offline(torch.nn.Module):
    def __init__(self,model):super().__init__();self.model=model
    def forward(self,x):return self.model(x)[0]
export=Offline(model).eval()
graph=work/'firered-offline.onnx';second=work/'firered-second-export.onnx'
def convert(path):
    torch.onnx.export(export,torch.zeros((1,128,80),dtype=torch.float32),str(path),opset_version=17,
        input_names=['features'],output_names=['probabilities'],
        dynamic_axes={'features':{1:'frames'},'probabilities':{1:'frames'}},dynamo=False,do_constant_folding=True)
    onnx.checker.check_model(str(path))
convert(graph);convert(second)
assert graph.read_bytes()==second.read_bytes(),'Nonreproducible ONNX graph'
sha=hashlib.sha256(graph.read_bytes()).hexdigest()
(work/'graph.sha').write_text(sha)
print('OFFICIAL_FIRERED_GRAPH deterministic SHA256',sha,'bytes',graph.stat().st_size,flush=True)
if os.environ.get('STUDIO_ANDROID_GRAPHS_ONLY') == '1':
    assert sha == '4b28743468c1b93e3ec4877b1b04000bbc4038d05021ea6bc21585880be58047'
    sys.exit(0)
opts=ort.SessionOptions();opts.intra_op_num_threads=1;opts.inter_op_num_threads=1;opts.enable_cpu_mem_arena=False
session=ort.InferenceSession(str(graph),sess_options=opts,providers=['CPUExecutionProvider'])
assert session.get_inputs()[0].name=='features' and session.get_inputs()[0].shape==[1,'frames',80]
assert session.get_outputs()[0].name=='probabilities' and session.get_outputs()[0].shape==[1,'frames',1]
ns,tool=load(up,package)
# Real pinned vendor scene detector and adapter (same core as Balanced, distinct
# 28/240 Fidelity override). No arbitrary scene geometry provided to Kotlin.
vendor=up/'semantic_audio_clustering.py';adapter=up/'semantic_adapter.py'
checked(vendor,'2249ade7e0c85154203aef5e375dceb4ce33313e')
checked(adapter,'a35c456b142a6995525d5c715b3407a77b56edfb')
spec=importlib.util.spec_from_file_location('pinned_semantic',vendor)
sem=importlib.util.module_from_spec(spec);sys.modules[spec.name]=sem;spec.loader.exec_module(sem)
method=next(n for n in ast.walk(ast.parse(adapter.read_bytes())) if isinstance(n,ast.FunctionDef) and n.name=='_transform_and_split')
scope=dict(Path=Path,List=List,Tuple=Tuple,np=np,sf=sf,logger=logging.getLogger('fidelity'))
exec(compile(ast.Module(body=[method],type_ignores=[]),'pinned Semantic adapter','exec'),scope)
speech=np.fromfile(neutral,dtype='<f4')
long=np.concatenate([speech,speech,np.zeros(480000,np.float32),speech,speech])
# Deterministic CC BY speech and digital silence only. No cut times are supplied to either detector.
multiscene=np.concatenate([np.tile(speech,4),np.zeros(32*16000,np.float32),np.tile(speech,4)])
cases=[('neutral-9s','scenes',speech),('neutral-long-silence','scenes',long),('neutral-multiscene-104s','scenes',multiscene),
       ('quiet-neutral','scenes',speech*.1),('true-silence','direct',np.zeros(32678,np.float32)),
       ('two-frame-audio','direct',speech[32000:32560]),('fractional-tail','direct',speech[:32769])]
if os.environ.get("STUDIO_FIDELITY_HELDOUT")=="1":
    path=work.parent/'heldout-ja.f32'
    exact(path,'7496292c34b533ec81d113dc6f257ac7a498bcb74677ac1027fc3a39ece7c9a2')
    cases.append(('neutral-heldout-94s','scenes',np.fromfile(path,'<f4')))
case_rows=[];native_rows=0;max_delta=0.
def official_features(d,audio):
    global native_rows,max_delta
    file=d/'official-input.wav'
    sf.write(file,audio.astype(np.float32),16000,subtype='PCM_16')
    x,duration=feat.extract(str(file))
    assert x.dtype==torch.float32 and x.shape==((len(audio)-400)//160+1,80)
    assert len(x)>=2 and duration==len(audio)/16000.
    with torch.no_grad():p=model(x.unsqueeze(0))[0].squeeze(0).squeeze(-1).cpu().numpy()
    assert len(p)==len(x)
    a=x.cpu().numpy().astype('<f4')
    ort_result=session.run(['probabilities'],{'features':a[None]})[0].reshape(-1)
    assert np.isfinite(p).all() and np.isfinite(ort_result).all()
    delta=float(np.max(np.abs(p-ort_result)));assert delta<=1e-5,delta
    max_delta=max(max_delta,delta);native_rows+=len(p)
    a.tofile(d/'features.f32');p.astype('<f4').tofile(d/'probs.f32')
    pcm16,sr=sf.read(file,dtype='int16');assert sr==16000
    pcm16.astype('<i2').tofile(d/'pcm.i16')
    raw=feat.fbank((sr,pcm16))
    assert raw.dtype==np.float32 and raw.shape==a.shape
    raw.astype('<f4').tofile(d/'raw.f32')
    for label in ('CONSERVATIVE','BALANCED','AGGRESSIVE'):
        (d/f'{label}.tsv').write_text(row(ns,tool,label,d.name,audio,p)+'\n')
    print('OFFICIAL_FIRE_RED_FEATURES',d.name,'rows',len(p),'PyTorch vs Python ORT max delta',delta,flush=True)
for name,mode,raw in cases:
    d=work/name;d.mkdir(exist_ok=True)
    wav=d/'source.wav';sf.write(wav,raw,16000,subtype='PCM_16')
    audio,sr=sf.read(wav,dtype='float32');assert sr==16000
    audio.astype('<f4').tofile(d/'source.f32')
    if name=='neutral-long-silence':
        assert hashlib.sha256((d/'source.f32').read_bytes()).hexdigest()=='a896ff28f8f8595f1fadd6fc9022d2abfcefab30e8725a6239e7080cc5c7fd0a'
    if name=='neutral-multiscene-104s':
        assert len(audio)==1664000 and hashlib.sha256((d/'source.f32').read_bytes()).hexdigest()=='e1e6ee85a492082525369726b6c61fa58f22a2ed9c139d231128231d527dfe0b'
    if name=='neutral-heldout-94s':
        assert len(audio)==1512000 and hashlib.sha256((d/'source.f32').read_bytes()).hexdigest()=='c20e39a25808d0deac1e0c898077966c09d376d182080040099e570ee53838f4'
    if mode=='direct':official_features(d,audio)
    else:
        meta=d/'semantic.json'
        config=sem.SegmentationConfig(min_duration=28.,max_duration=240.,snap_window=6.,clustering_threshold=22.,sample_rate=16000)
        sem.process_movie_v7(str(wav),str(meta),config=config)
        import json
        obj=types.SimpleNamespace(config=types.SimpleNamespace(preserve_original_sr=True,sample_rate=16000),semantic_metadata=json.loads(meta.read_text()),scenes_detected=[],progress_callback=None)
        scene_dir=d/'vendor-scenes';scene_dir.mkdir(exist_ok=True)
        scenes=scope['_transform_and_split'](obj,wav,scene_dir,name)
        rows=[]
        for i,(path,start,end,_) in enumerate(scenes):
            pcm,sr=sf.read(path,dtype='float32');assert sr==16000
            first=max(0,int(start*16000));last=min(len(audio),int(end*16000))
            assert np.array_equal(pcm,audio[first:last])
            scene=d/f'scene-{i}';scene.mkdir(exist_ok=True)
            pcm.astype('<f4').tofile(scene/'scene.f32');official_features(scene,pcm)
            rows.append(f'{i}\t{start}\t{end}\t{first}\t{last}')
        assert rows
        if name=='neutral-heldout-94s':
            cuts=[(s['timestamps']['start'],s['timestamps']['end']) for s in obj.semantic_metadata['segments']]
            # Output assertions only. Neither detector receives boundaries or speaker labels.
            assert cuts==[(0.,53.664),(53.664,94.5)],cuts
            print('PINNED_HELDOUT_DETECTED',cuts,flush=True)
        (d/'scenes.tsv').write_text('\n'.join(rows)+'\n')
        print('FIDELITY_PINNED_SEMANTIC',name,rows,flush=True)
    case_rows.append(f'{name}\t{mode}')
(work/'cases.tsv').write_text('\n'.join(case_rows)+'\n')
print('OFFICIAL_FIRERED_PYTORCH_VS_PYTHON_ORT exact source features',native_rows,'rows max_probability_delta',max_delta,flush=True)
