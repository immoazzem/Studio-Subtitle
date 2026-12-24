#!/usr/bin/env python3
"""Determine effective Fast/Faster batched CT2 settings from exact pinned sources.
Executes real config mapping, wrapper filtering, stable-ts routing and upstream
TranscriptionOptions construction. Only the actual ASR call is intercepted.
No model inference from this settings-only proof; separate cached job uses
these exact derived options with actual engine and input features.
"""
import ast,hashlib,importlib.util,inspect,json,logging,sys
from pathlib import Path
from types import SimpleNamespace
from typing import *
import numpy as np
from pydantic import BaseModel,Field
import tokenizers

WJAV_BLOBS={
'stable_ts.py':'8b6896bb5a7fc3511a057dd8d415157667c305d6',
'legacy.py':'afb2d5c473209f6330037ed32e4259f24bd8c2d8',
'stable_ts_asr.py':'d0331682439a6310fefa59009a7a4c933cd81afd',
'stable-faster.py':'0033667eae5745464f1b841e558ea151ba1168c2',
'stable-utils.py':'607103e30f5580a3428c39be9744d3cd570f267b',
'stable-non-whisper-transcribe.py':'9311d22d3a051cbce0a81cc290dc322e9a95d85f',
}
def pinned_blob(root,name):
    raw=(root/name).read_bytes()
    assert hashlib.sha1(b'blob '+str(len(raw)).encode()+b'\0'+raw).hexdigest()==WJAV_BLOBS[name],name
    return ast.parse(raw)
def by_name(tree,name):
    return next(x for x in tree.body if getattr(x,'name','')==name)
def execute(nodes,ns,where='pinned source'):
    body=[ast.ImportFrom(module='__future__',names=[ast.alias('annotations')],level=0),*nodes]
    exec(compile(ast.fix_missing_locations(ast.Module(body=body,type_ignores=[])),where,'exec'),ns)
def derive(root,tokenizer_path):
    root=Path(root);tokenizer_path=Path(tokenizer_path)
    assert hashlib.sha256(tokenizer_path.read_bytes()).hexdigest()=='fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab'
    tokenizer_py=root/'tokenizer.py';transcribe_py=root/'transcribe.py'
    assert hashlib.sha256(tokenizer_py.read_bytes()).hexdigest()=='614a96b6a9660096e4f4e9fbe8860cd75ad250dce8e85a847998a3d6d48165d2'
    assert hashlib.sha256(transcribe_py.read_bytes()).hexdigest()=='5d5ffb00018561d3d529b2c72e1d9f5fff055bea725f3cccc7c6c67f5cc8ffe4'
    spec=importlib.util.spec_from_file_location('pinned_tokenizer',tokenizer_py);tk=importlib.util.module_from_spec(spec);spec.loader.exec_module(tk)
    tok=tk.Tokenizer(tokenizers.Tokenizer.from_file(str(tokenizer_path)),True,task='transcribe',language='ja')
    cfg=pinned_blob(root,'stable_ts.py')
    cn=dict(BaseModel=BaseModel,Field=Field,ASRComponent=object,register_asr=lambda cls:cls,
        Any=Any,Callable=Callable,List=List,Optional=Optional,Union=Union)
    exec(compile(ast.Module(body=[by_name(cfg,'StableTSOptions'),by_name(cfg,'StableTSASR')],type_ignores=[]),'pinned options','exec'),cn)
    assert cn['StableTSASR'].model_id=='large-v2'
    legacy=pinned_blob(root,'legacy.py');l={}
    execute([by_name(legacy,n) for n in ('_filter_none_values','_get_backend_name','_map_to_legacy_structure')],l)
    wrapper=pinned_blob(root,'stable_ts_asr.py');cls=by_name(wrapper,'StableTSASR')
    keep={'_prepare_transcribe_parameters','_filter_parameters_for_backend','_ensure_ctranslate2_compatibility'}
    cls.body=[n for n in cls.body if getattr(n,'name','') in keep or isinstance(n,ast.Assign)]
    w=dict(logger=logging.getLogger('qa'),logging=logging,Dict=Dict)
    execute([cls],w)
    # Actual stable-ts faster_transcribe and isolate_useful_options (pinned fork);
    # substitute ONLY the transcribe_any ASR entry body to return captured kwargs
    # with the exact original signature. All parameter filtering remains actual.
    st=pinned_blob(root,'stable-faster.py');utils=pinned_blob(root,'stable-utils.py')
    non=pinned_blob(root,'stable-non-whisper-transcribe.py');fn=by_name(non,'transcribe_any')
    fn.body=[ast.Return(value=ast.Name(id='inference_kwargs',ctx=ast.Load()))]
    ss=dict(np=np,inspect=inspect,audioloader_not_supported=lambda _:None,
        convert_demucs_kwargs=lambda denoiser,options,**kwargs:(denoiser,options),
        is_faster_whisper_on_pt=lambda:False)
    execute([by_name(utils,'get_func_parameters'),by_name(utils,'isolate_useful_options'),fn,
        by_name(st,'faster_transcribe'),by_name(st,'_inner_transcribe')],ss)
    tree=ast.parse(transcribe_py.read_bytes());batched=by_name(tree,'BatchedInferencePipeline')
    method=by_name(batched,'transcribe')
    defaults={a.arg:ast.literal_eval(v) for a,v in zip(method.args.args[-len(method.args.defaults):],method.args.defaults)}
    defaults.update({a.arg:ast.literal_eval(v) for a,v in zip(method.args.kwonlyargs,method.args.kw_defaults) if v is not None})
    opt_assign=next(n for n in method.body if isinstance(n,ast.Assign) and any(isinstance(t,ast.Name) and t.id=='options' for t in n.targets))
    # Actual Python generation and prompt functions can be used by the real cached compare.
    base=dict(np=np,TranscriptionOptions=SimpleNamespace,tokenizer=tok,Tokenizer=tk.Tokenizer,
        Tuple=Tuple,List=List,Optional=Optional,Dict=Dict,Union=Union,Iterable=Iterable)
    execute([by_name(tree,'get_suppressed_tokens'),by_name(by_name(tree,'WhisperModel'),'get_prompt'),
        by_name(batched,'generate_segment_batched')],base)
    class StopCapture(Exception):pass
    capture={}
    def stop(audio,**kwargs):
        capture.update(kwargs);raise StopCapture()
    model=SimpleNamespace(feature_extractor=SimpleNamespace(sampling_rate=16000),batch_inference_pipeline=SimpleNamespace(transcribe=stop))
    out={}
    for name,preset in cn['StableTSASR'].presets.items():
        cfg={'pipeline_name':'fast','sensitivity_name':name,'asr_name':'stable_ts','vad_name':'none','model':{'model_name':'large-v2'},
             'params':{'asr':preset.model_dump(),'vad':{}},'features':{},'task':'transcribe','language':'ja'}
        mapped=l['_map_to_legacy_structure'](cfg,{})
        obj=w['StableTSASR']();obj.turbo_mode=True;obj.task='transcribe';obj.language='ja'
        obj.decoder_params=mapped['params']['decoder'];obj.provider_params=mapped['params']['provider'];obj.stable_ts_options={}
        opts=obj._prepare_transcribe_parameters()
        assert opts['batch_size']==8 and opts['language']=='ja'
        inference=ss['faster_transcribe'](model,np.zeros(1,np.float32),**opts)
        capture.clear()
        try:ss['_inner_transcribe'](**inference);raise AssertionError('batched call did not reach capture')
        except StopCapture:pass
        assert capture['batch_size']==8
        # Confirm no unknown keys survive after actual stable-ts filtering.
        assert all(k in defaults for k in capture),set(capture)-set(defaults)
        env={**base,**defaults,**capture}
        execute([opt_assign],env)
        effective=env['options']
        assert effective.condition_on_previous_text is False
        assert effective.max_initial_timestamp==0.0 and effective.temperatures==(0.0,)
        assert effective.without_timestamps is False and effective.word_timestamps is True
        assert effective.length_penalty==1 and effective.repetition_penalty==1 and effective.no_repeat_ngram_size==0
        expected={'conservative':(1,1.5,True,88),'balanced':(2,2.,True,88),'aggressive':(5,2.5,False,0)}
        assert (effective.beam_size,effective.patience,effective.suppress_blank,len(effective.suppress_tokens))==expected[name]
        if name=='aggressive':
            assert preset.condition_on_previous_text is True and capture['condition_on_previous_text'] is True
            assert capture['suppress_tokens']==[] and effective.suppress_tokens==[]
        else:
            assert 'suppress_tokens' not in capture
            assert effective.suppress_tokens==base['get_suppressed_tokens'](tok,[-1])
        out[name]=effective
        print('PINNED EFFECTIVE BATCH PROFILE',name,json.dumps({
            'beam':effective.beam_size,'patience':effective.patience,'suppress_blank':effective.suppress_blank,
            'suppressed_token_count':len(effective.suppress_tokens),
            'condition_previous_requested':capture.get('condition_on_previous_text'),
            'condition_previous_effective':effective.condition_on_previous_text,
            'temperature':effective.temperatures,
            'unused_python_initial_timestamp':effective.max_initial_timestamp
        }),flush=True)
    return tok,base,out

if __name__=='__main__':
    derive(Path(sys.argv[1]),Path(sys.argv[2]))
