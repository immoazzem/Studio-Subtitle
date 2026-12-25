"""Reference from the pinned official OpenAI repository and a small genuine checkpoint.
No reference logits, graphs, tokens, or model weights are committed. Encodings and
token choices are recomputed from the original PyTorch encoder / cached inference
and actual suppression filters, not an ORT reimplementation of the expected values.
"""
import hashlib, sys
from pathlib import Path
import numpy as np
import onnx
import torch

source, checkpoint, neutral, dest = map(Path, sys.argv[1:])
dest.mkdir(parents=True,exist_ok=True)
def sha(path):
    with path.open('rb') as f:
        return hashlib.file_digest(f,'sha256').hexdigest()
pinned = {
    '__init__.py':'79ecbed714783b6230931a3dba6d5da6d386e2d44f9fc27256e4fc72751e1f62',
    'model.py':'f82b0f40e29076506f1e34607a8008782f0586750a8e8bd6d8e1cee5c41b9329',
    'decoding.py':'94084fedc5af74cabf8e1883a85552700057081f00ea669ad49435ecb29039db',
    'timing.py':'bb091c973c428697012f0f8d1b4f5f3a605cd93c5d1c129957f712a6a878a59c',
    'tokenizer.py':'3b48e361a7e95b4ec0356ca6d72bba635778aa10269153136ee7bc34cae30b85',
    'audio.py':'36ed287b2de3eaf40207cd2a44a8d45d57ea5c212a39df07401d4fcb4d5a5a1a',
    'transcribe.py':'176f5ab30e961bec2a7872f5701a1f5bf3cbfc77946e50512f0f0cf00a1ceacf',
    'assets/multilingual.tiktoken':'b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126',
    'assets/mel_filters.npz':'7450ae70723a5ef9d341e3cee628c7cb0177f36ce42c44b7ed2bf3325f0f6d4c'
}
for f,h in pinned.items():assert sha(source/'whisper'/f)==h,f
assert checkpoint.stat().st_size==75572083 and sha(checkpoint)=='65147644a518d12f04e32d6f3b26facc3f8dd46e5390956a9424a650c0ce22b9'
assert sha(neutral)=='826a0088803dc1b4d095c5e804921d9778864540ffffd83fb3f2f3e7a38f7ebd'
sys.path.insert(0,str(source))
import whisper
from whisper.model import ModelDimensions, Whisper, disable_sdpa
from whisper.decoding import DecodingOptions, DecodingTask
from whisper.audio import log_mel_spectrogram,pad_or_trim,N_SAMPLES,N_FRAMES
assert Path(whisper.__file__).resolve().parent==(source/'whisper').resolve()
assert torch.__version__.split('+')[0]=='2.11.0' and onnx.__version__=='1.20.1'
torch.set_num_threads(1);torch.set_num_interop_threads(1)
data=torch.load(checkpoint,map_location='cpu',weights_only=True)
dims=ModelDimensions(**data['dims'])
assert (dims.n_mels,dims.n_audio_ctx,dims.n_audio_state,dims.n_audio_layer,dims.n_text_layer,dims.n_vocab)==(80,1500,384,4,4,51865)
model=Whisper(dims).float().eval();model.load_state_dict(data['model_state_dict'],strict=True)
del data

def emit_graphs():
    # Export unmodified official module forwards with the official fallback attention kernels.
    # The independent numerical reference below uses default SDPA, not these trace outputs.
    mel=torch.zeros((1,80,3000));feats=torch.zeros((1,1500,384))
    class FullPrefix(torch.nn.Module):
        def __init__(self,d):super().__init__();self.d=d
        def forward(self,tokens,features):return self.d(tokens,features)
    with torch.inference_mode(),disable_sdpa():
        for n,mod,inputs,ins,outs,axes in [
          ('encoder',model.encoder,(mel,),['mel'],['features'],None),
          ('decoder',FullPrefix(model.decoder).eval(),(torch.tensor([[50258,50266,50359]]),feats),['tokens','features'],['logits'],{'tokens':{1:'prefix'},'logits':{1:'prefix'}})]:
            p=dest/(n+'.onnx')
            torch.onnx.export(mod,inputs,str(p),opset_version=17,dynamo=False,external_data=False,
                input_names=ins,output_names=outs,dynamic_axes=axes,do_constant_folding=True)
            graph=onnx.load(p,load_external_data=False)
            if n=='decoder':
                # Torch exporter leaves a symbolic dimension for batch on the final cast
                # even though BOTH inputs have static batch=1. Stamp that true constraint;
                # Kotlin also validates the concrete shape of every runtime output.
                dim=graph.graph.output[0].type.tensor_type.shape.dim[0]
                assert dim.dim_param or dim.dim_value==1
                dim.ClearField('dim_param');dim.dim_value=1
                onnx.save_model(graph,p,save_as_external_data=False)
            assert all(t.data_location!=onnx.TensorProto.EXTERNAL for t in graph.graph.initializer)
            assert not graph.functions and not any(i.domain not in ('','ai.onnx') for i in graph.opset_import)
            onnx.checker.check_model(graph);del graph
            (dest/(n+'.sha')).write_text(sha(p)+'\n')
            print('PINNED_TINY_GRAPH',n,p.stat().st_size,sha(p),flush=True)
emit_graphs()
if __import__('os').environ.get('STUDIO_ANDROID_GRAPHS_ONLY') == '1':
    from alignment_reference import export_alignment
    # Named loader applies the official Tiny alignment-head mask; the checkpoint is already pinned above.
    export_alignment(whisper.load_model('tiny', device='cpu', download_root=str(checkpoint.parent)).float().eval(), dest)
    (dest/'multilingual.tiktoken').write_bytes((source/'whisper/assets/multilingual.tiktoken').read_bytes())
    sys.exit(0)
def csv(items):return ','.join(map(str,items)) or '-'
def flat(t,p):t.detach().numpy().astype('<f4',copy=False).tofile(p)
def oracle_case(case, prompt, pcm):
    path=dest/case;path.mkdir(exist_ok=True)
    pcm.astype('<f4',copy=False).tofile(path/'pcm.f32')
    # OpenAI transcribe: global pad/log -> content-only slice -> positive-zero pad in MEL space.
    m=log_mel_spectrogram(torch.from_numpy(pcm),n_mels=80,padding=N_SAMPLES)
    m=pad_or_trim(m[:,:m.shape[-1]-N_FRAMES],N_FRAMES)[None,...]
    flat(m,path/'mel.f32'); features=model.encoder(m);flat(features,path/'encoded.f32')
    task=DecodingTask(model,DecodingOptions(language='ja',task='transcribe',temperature=0.,beam_size=2,
        patience=1.,fp16=False,without_timestamps=False,max_initial_timestamp=0.,prompt=prompt))
    t=task.tokenizer
    assert t.timestamp_begin==50364 and t.eot==50257 and t.no_speech==50362 and t.sot_prev==50361
    assert task.logit_filters[-1].max_initial_timestamp_index is None
    ids=list(task.initial_tokens);begin=task.sample_begin
    promptids=[] if prompt is None else t.encode(' '+prompt.strip())
    (path/'initial.tsv').write_text(csv(promptids)+'\t'+csv(ids)+'\t'+str(task.sot_index)+'\n')
    rows=[]
    def row(label,sampled,result):
        latest=result[0,-1].contiguous();flat(latest,path/(label+'.f32'))
        filt=latest[None,:].clone();tokens=torch.tensor([ids+sampled])
        for rule in task.logit_filters:rule.apply(filt,tokens)
        torch.isfinite(filt[0]).numpy().astype('uint8').tofile(path/(label+'.u8'))
        top=filt[0].topk(2).indices.tolist()
        assert filt[0,top[1]].isfinite() and filt[0,top[0]]>filt[0,top[1]]
        rows.append('\t'.join([label,csv(sampled),csv(top)]))
        return top[0]
    # Successive cached steps use actual upstream PyTorchInference and its KV hooks.
    # Exercise rank/filters of one hypothesis only; these are NOT chosen beam-2 transcripts.
    sampled=[]
    try:
        for i in range(5):
            logits=task.inference.logits(torch.tensor([ids+sampled]),features)
            if i==0:
                sotlogits=logits[0,task.sot_index]
                flat(sotlogits,path/'sot.f32')
                (path/'nospeech').write_text(str(float(sotlogits.softmax(-1)[t.no_speech])))
            token=row('natural'+str(i),sampled,logits)
            if token==t.eot:break
            sampled.append(token)
    finally:task.inference.cleanup_caching()
    # Teacher-forced legal shapes exercise boundaries that either recording could miss,
    # with a fresh official full-prefix decode for each (no stale cache).
    probes=[[t.timestamp_begin+10],[t.timestamp_begin,197,197],
            [t.timestamp_begin,197,t.timestamp_begin+20],
            [t.timestamp_begin,197,t.timestamp_begin+20,t.timestamp_begin+20]]
    for i,seq in enumerate(probes):
        row('probe'+str(i),seq,model.decoder(torch.tensor([ids+seq]),features))
    from beam_reference import write_beam_reference
    patience=1.0 if case=='speech' else 1.2
    write_beam_reference(model,m,prompt,patience,None,path/'beam-full.tsv')
    if case=='speech':write_beam_reference(model,m,prompt,patience,3,path/'beam-3.tsv')
    (path/'rows.tsv').write_text('\n'.join(rows)+'\n')
    print('OFFICIAL_PYTORCH_TINY_ORACLE',case,len(rows),'sampled-path',sampled,flush=True)
with torch.inference_mode():
    oracle_case('speech',None,np.fromfile(neutral,'<f4'))
    oracle_case('quiet-prompt','音声の確認。',np.zeros(16000,dtype='<f4'))
from alignment_reference import compare_named
with torch.inference_mode():compare_named(checkpoint,dest,source)
from wordpost_reference import synthetic
synthetic(source,dest)
print('INDEPENDENT_OPENAI_WHISPER_TINY_REFERENCE_COMPLETE',flush=True)

from multiwindow_reference import main as full_clip_reference
full_clip_reference(source,checkpoint,checkpoint.parent/'distinct-ja.f32',dest)
