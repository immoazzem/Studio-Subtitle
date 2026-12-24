#!/usr/bin/env python3
"""Actual selected Fast project composition vs independent upstream native generation and timeline.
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

source,model,up,vad_model,second,work=map(Path,sys.argv[1:])
model=model.resolve();up=up.resolve();work=work.resolve()
import base64,srt,onnxruntime as ort,tempfile
from datetime import timedelta
from generate_default_regroup_cases import regroup_namespace,source_words
assert ctranslate2.__version__=='4.8.3'
assert hashlib.sha256(source.read_bytes()).hexdigest()=='a896ff28f8f8595f1fadd6fc9022d2abfcefab30e8725a6239e7080cc5c7fd0a'
assert hashlib.sha256(vad_model.read_bytes()).hexdigest()=='914fd98ac0a73d69ba1e70c9b1d66acb740eff90500dfde08b89a961b168a6a9'
assert hashlib.sha256(second.read_bytes()).hexdigest()=='f6f4407b41e05e277e7f5cfd9b9ae957b1dfe763c6076a934734c0b448e09b31'
assert hashlib.sha256((up/'vad.py').read_bytes()).hexdigest()=='cf788bf47ae41f117020338e4d2a2f041640ae8f6d75cf528c53a6536d55eaeb'
assert hashlib.sha256(Path(srt.__file__).read_bytes()).hexdigest()=='26c30c92f3b6624d6f135a2cef0f3065a969a6ccd6eb49b3ff42f20d1319dd3c'
tokenizer,ns,profiles=derive(up,model/'tokenizer.json')
vad=ast.parse((up/'vad.py').read_bytes())
keep={'VadOptions','get_speech_timestamps','collect_chunks','SileroVADModel'}
vad.body=[n for n in vad.body if getattr(n,'name','') in keep]
vns=dict(np=np,dataclass=dataclass,Dict=Dict,List=List,Optional=Optional,Tuple=Tuple)
exec(compile(vad,'pinned faster-whisper VAD','exec'),vns)
detector=vns['SileroVADModel'](str(vad_model));vns['get_vad_model']=lambda:detector
pcm=np.fromfile(source,dtype='<f4')
seen={};records=[];scene_info={};result_cues={}
for line in (work/'scenes.tsv').read_text().splitlines():
    profile,index,a,b,offset,end,gate=line.split('\t');index,a,b=int(index),int(a),int(b)
    seen.setdefault(profile,[]).append((index,a,b))
    d=work/profile/f'scene-{index}';audio=pcm[a:b];scene_info[(profile,index)]=(offset,end,a,b,gate)
    spans=vns['get_speech_timestamps'](audio,vns['VadOptions'](max_speech_duration_s=30,min_silence_duration_ms=160))
    chunks,meta=vns['collect_chunks'](audio,spans,max_duration=30)
    packed=[x for x in chunks if len(x)]
    recorded=[dict(start=int(a),end=int(b)) for a,b in (l.split('\t') for l in (d/'spans.tsv').read_text().splitlines())]
    assert [(s['start'],s['end']) for s in spans]==[(s['start'],s['end']) for s in recorded],(profile,index)
    if not packed:
        assert gate=='NO_SPEECH_PLAN' and not (d/'packet.fst1').exists()
        assert (d/'diagnostic.tsv').read_text().strip()=='F\tNO_SPEECH_PLAN\tnull\tnull\tnull\tnull\tnull\tnull'
        result_cues[(profile,index)]=([],True)
        continue
    assert 1<=len(packed)<=8
    for i,x in enumerate(packed):
        got=np.fromfile(d/f'window-{i}.f32',dtype='<f4');assert np.array_equal(x,got),(profile,index,i,'packed PCM')
    native_rows=[json.loads(l) for l in (d/'native.jsonl').read_text().splitlines() if l.startswith('{')]
    packet=(d/'packet.fst1').read_bytes()
    assert len(native_rows)==len(packed) and struct.unpack_from('<IIII',packet)==(0x31545346,len(packet),len(packed),0)
    records.append((f'{profile}-scene-{index}',profile,packed,native_rows,len(packet),d,audio,recorded,index,gate))
assert seen=={'conservative':[(0,0,1056000)],'balanced':[(0,0,326624),(1,315424,1056000)],'aggressive':[(0,0,303584),(1,292384,767488),(2,760864,1056000)]},seen
assert len(records)==5
print('ACTUAL_FAST_PROJECT exact pinned inner VAD/packed PCM in all 6 scenes; one silent scene no native call',flush=True)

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
# Capture the original upstream per-word token grouping before forward drops those IDs.
merge=ns['merge_punctuations']
def observed_merge(alignment,prepend,append):
    merge(alignment,prepend,append)
    cap.setdefault('merged_words',[]).append([(w['word'],list(w['tokens'])) for w in alignment if w['word']])
ns['merge_punctuations']=observed_merge
time_ns=regroup_namespace(up/'timing')
options_ort=ort.SessionOptions();options_ort.intra_op_num_threads=1;options_ort.inter_op_num_threads=1;options_ort.enable_cpu_mem_arena=False
silero=ort.InferenceSession(str(second),sess_options=options_ort,providers=['CPUExecutionProvider'])
thresholds={'conservative':.35,'balanced':.25,'aggressive':.1}
def parse_words(s):
    out=[]
    if s:
        for line in s.split(';'):
            a,b,c,d,e=line.split(',')
            out.append(dict(word=base64.b64decode(a).decode(),tokens=[int(i) for i in b.split('.') if i],start=float(c),end=float(d),probability=float(e)))
    return out
def compare_words(a,b):
    assert len(a)==len(b),(len(a),len(b))
    for x,y in zip(a,b):
        assert (x['word'],x['tokens'])==(y['word'],y['tokens']),(x,y)
        np.testing.assert_allclose([x['start'],x['end']],[y['start'],y['end']],atol=1e-12,rtol=0)
        np.testing.assert_allclose(x['probability'],y['probability'],atol=1e-7,rtol=0)
def compare_segments(actual,expected):
    assert len(actual)==len(expected),(len(actual),len(expected))
    for a,b in zip(actual,expected):
        assert a['tokens']==b['tokens']
        np.testing.assert_allclose([a['start'],a['end']],[b['start'],b['end']],atol=1e-12,rtol=0)
        compare_words(a['words'],b['words'])
def snapshots(parts,metadata=None):
    return [dict(start=float(s.start),end=float(s.end),tokens=s.tokens if metadata is None else metadata[id(s)],
        words=[dict(word=w.word,tokens=list(w.tokens),start=float(w.start),end=float(w.end),probability=float(w.probability)) for w in s.words]) for s in parts]
def boolval(v):return None if v=='null' else v=='true'
def check_timing(profile,index,dir,audio,spans,reference,native_rows,gate):
    got={tag:[] for tag in ('I','R','O','A','Z','M')};stages=[[] for _ in range(7)]
    flags=None
    for row in (dir/'diagnostic.tsv').read_text().splitlines():
        x=row.split('\t')
        if x[0] in ('I','R','O','A','Z'):
            got[x[0]].append(dict(start=float(x[1]),end=float(x[2]),tokens=[int(i) for i in x[3].split(',') if i],words=parse_words(x[4])))
        elif x[0]=='M':got['M'].append((float(x[1]),float(x[2])))
        elif x[0]=='Q':stages[int(x[1])].append(parse_words(x[2]))
        elif x[0]=='F':assert x[1]==gate;flags=list(map(boolval,x[2:]))
        else:raise AssertionError(row)
    assert flags is not None
    raw=[];raw_ids=[]
    assert len(reference)==len(cap['merged_words'])
    for refwin,groups,native in zip(reference,cap['merged_words'],native_rows):
        words=[w for s in refwin for w in s['words']]
        assert len(words)==len(groups)
        for word,(text,ids) in zip(words,groups):
            assert word['word']==text and ids
            word['tokens']=ids
        for s,seg in zip(refwin,native['segments'],strict=True):
            assert s['tokens']==seg['tokens']
            raw_ids.extend(t for t in seg['tokens'] if t<50257)
            raw.append(SimpleNamespace(tokens=seg['tokens'],start=s['start'],end=s['end'],words=[
                SimpleNamespace(word=w['word'],tokens=w['tokens'],start=w['start'],end=w['end'],probability=w['probability']) for w in s['words']]))
    compare_segments(got['I'],snapshots(raw))
    if any(n['deferred_text'] for n in native_rows):
        assert gate=='DEFERRED_RAW_TEXT' and all(x is None for x in flags) and not any(got[t] for t in ('R','O','A','Z','M')) and not any(stages)
        result_cues[(profile,index)]=([],False)
        print('EXACT DEFERRED RAW',profile,index,'no second detector or subtitle',flush=True)
        return (0,0,0)
    # Independent native Python ONNX state resets at every actual scene.
    # Previous JIT-vs-ONNX candidate proof remains separate from this run.
    state=np.zeros((2,1,128),np.float32);ctx=np.zeros(64,np.float32);probs=[]
    for at in range(0,len(audio),512):
        chunk=audio[at:at+512]
        if len(chunk)<512:chunk=np.pad(chunk,(0,512-len(chunk)))
        out,state=silero.run(None,{'input':np.concatenate([ctx,chunk]).reshape(1,576),'state':state,'sr':np.array(16000,np.int64)})
        ctx=chunk[-64:];probs.append(float(out.item()))
    intervals=time_ns['mask2timing'](np.asarray(probs)<thresholds[profile],second_per_unit=.032,min_start=0.,max_end=round(len(audio)/16000,3))
    intervals=[] if intervals is None else list(zip(*intervals))
    assert got['M']==intervals,(profile,index,'silence')
    restored=list(time_ns['restore_speech_timestamps'](raw,spans,16000))
    want_r=snapshots(restored)
    res=time_ns['WhisperResult']()
    res.segments=[time_ns['Segment'](words=[dict(word=w.word,tokens=w.tokens,start=w.start,end=w.end,probability=w.probability) for w in s.words],
        tokens=s.tokens,start=s.start,end=s.end,ignore_unused_args=True) for s in restored]
    res._ignore_special_periods=False;res._regroup_history=''
    meta={id(seg):s.tokens for seg,s in zip(res.segments,restored)}
    res.reassign_ids();res.force_order()
    ts=[t for s in res.all_words_or_segments() for t in (s.start,s.end)]
    assert all(a<=b for a,b in zip(ts,ts[1:]))
    omitted=snapshots([s for s in res.segments if not s.has_words],meta)
    res.remove_no_word_segments(any(s.has_words for s in res.segments))
    want_o=snapshots(res.segments,meta)
    starts=np.asarray([a for a,b in intervals]);ends=np.asarray([b for a,b in intervals])
    for s in res.segments:s.suppress_silence(starts,ends,min_word_dur=.1,word_level=True,nonspeech_error=.1,use_word_position=True)
    want_a=snapshots(res.segments,meta)
    def safe(segs):
        limit=len(audio)/16000
        return all(0<=s['start']<=s['end']<=limit and all(0<=w['start']<=w['end']<=limit for w in s['words']) for s in segs)
    def ordered(segs):
        ws=[w for s in segs for w in s['words']]
        return all(a['end']<=b['start'] for a,b in zip(ws,ws[1:]))
    coverage=raw_ids==[i for s in want_a for w in s['words'] for i in w['tokens']]
    bounds=safe(want_r+want_a) and ordered(want_a)
    assert flags[:2]==[coverage,bounds],(profile,index,flags,coverage,bounds)
    for tag,want in [('R',want_r),('O',want_o),('A',want_a),('Z',omitted)]:compare_segments(got[tag],want)
    if not (coverage and bounds):
        assert gate=='UNSAFE_TIMELINE' and flags[2:]==[None]*4 and not any(stages)
        result_cues[(profile,index)]=([],False)
        print('EXACT UNSAFE SCENE',profile,index,'raw retained, original-source flags',flags,flush=True)
        return (len(probs),len(intervals),sum(len(s['words']) for s in want_a))
    oracle_stages=[source_words(res)]
    calls=res.parse_regroup_algo('da',False);assert len(calls)==7
    for i,(method,kwargs,msg) in enumerate(calls):
        method(**kwargs)
        if i>0:oracle_stages.append(source_words(res))
    grouped=[dict(start=w[0]['start'],end=w[-1]['end'],words=w) for w in oracle_stages[-1]]
    complete=coverage and not any(i<50257 for s in omitted for i in s['tokens']) and raw_ids==[i for s in grouped for w in s['words'] for i in w['tokens']]
    group_bounds=bounds and safe(grouped) and ordered(grouped)
    assert flags[2:4]==[complete,group_bounds],(flags,complete,group_bounds)
    for a,b in zip(stages,oracle_stages):
        assert len(a)==len(b)
        for x,y in zip(a,b):compare_words(x,y)
    if complete and group_bounds:
        assert gate in ('UNSAFE_TIMELINE','MISSING_JAPANESE_MERGE_PHASES')
        assert flags[4] is not None and flags[5] is not None
        assert (gate=='MISSING_JAPANESE_MERGE_PHASES')==(flags[4] and flags[5])
    else:assert gate=='UNSAFE_TIMELINE' and flags[4:]==[None,None]
    result_cues[(profile,index)]=([(round(s['start']*1000),round(s['end']*1000),''.join(w['word'] for w in s['words'])) for s in grouped],complete and group_bounds)
    print('EXACT SOURCE TIMELINE AND REGROUP',profile,index,'prob rows',len(probs),'silence',len(intervals),'words',sum(len(s['words']) for s in want_a),'flags',flags,flush=True)
    return len(probs),len(intervals),sum(len(s['words']) for s in want_a)

total_windows=total_ids=total_pairs=total_probs=total_intervals=total_words=0
for label,profile,packed,native_rows,wire_bytes,d,audio,spans,index,gate in records:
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
    p,m,w=check_timing(profile,index,d,audio,spans,reference,native_rows,gate)
    total_probs+=p;total_intervals+=m;total_words+=w
    total_windows+=len(native_rows);total_ids+=ids;total_pairs+=pairs
# Compare actual historical stitching using the pinned function and library, on
# pre-dialogue regroup rows only. No final project SRT is written by Kotlin;
# temporary independent oracle files are deleted automatically.
stitch_py=up/'timing'/'srt_stitching.py'
raw=stitch_py.read_bytes()
assert hashlib.sha256(raw).hexdigest()=='5735ef396ecf6068bc77c0d3c55942f42f5bd80dcf3cb0cf2000018fa9980927'
class Logger:
    def debug(self,*a):pass
    def warning(self,*a):pass
    def error(self,*a):raise AssertionError(a)
cls=next(x for x in ast.parse(raw).body if isinstance(x,ast.ClassDef) and x.name=='SRTStitcher')
scope=dict(Path=Path,List=List,Tuple=Tuple,timedelta=timedelta,srt=srt,logger=Logger())
exec(compile(ast.Module(body=[cls],type_ignores=[]),'pinned actual stitching','exec'),scope)
for profile,scene_rows in seen.items():
    expected=[];refs=[]
    with tempfile.TemporaryDirectory() as temp:
        root=Path(temp);info=[]
        for index,a,b in scene_rows:
            offset,end,_,_,gate=scene_info[(profile,index)]
            cues,prior=result_cues[(profile,index)]
            if not cues:continue
            path=root/f'{index}.srt'
            path.write_text(''.join(srt.Subtitle(index=i+1,start=timedelta(milliseconds=x),end=timedelta(milliseconds=y),content=t).to_srt() for i,(x,y,t) in enumerate(cues)))
            info.append((path,float(offset)))
            refs.extend((index,i,x,y,t,a,b) for i,(x,y,t) in enumerate(cues))
        original=srt.compose;observed=[]
        def capture(rows,*a,**kw):
            observed.extend(rows);return original(rows,*a,**kw)
        srt.compose=capture
        try:count=scope['SRTStitcher']().stitch(info,root/'result.srt')
        finally:srt.compose=original
        assert count==len(refs)==len(observed)
        composed=list(srt.parse((root/'result.srt').read_text()))
        keys={(s.start,s.end,s.content) for s in composed}
        for sub in sorted(observed):
            index,i,x,y,t,a,b=refs[sub.index-1]
            offset=round(float(scene_info[(profile,index)][0])*1000)
            start=sub.start//timedelta(milliseconds=1);end=sub.end//timedelta(milliseconds=1)
            repaired=end!=offset+y;would=(sub.start,sub.end,sub.content) in keys
            in_bounds=0<=x<=y and y*16<=b-a and 0<=start<end and end*16<=len(pcm)
            expected.append([str(index),str(i),str(x),str(y),str(start),str(end),str(repaired).lower(),str(would).lower(),str(in_bounds).lower()])
    actual=[l.split('\t') for l in (work/profile/'offsets.tsv').read_text().splitlines()]
    assert actual==expected,(profile,'historical stitching',actual,expected)
    safe=all(result_cues[(profile,index)][1] for index,_,_ in scene_rows) and all(r[6]=='false' and r[7]=='true' and r[8]=='true' for r in expected)
    assert (work/profile/'offset-flag.txt').read_text()==str(safe).lower()
    print('EXACT HISTORICAL OFFSET DIAGNOSTIC',profile,'rows',len(expected),'prior-safe',safe,flush=True)
print('ACTUAL_FAST_PROJECT_COMPOSED_REFERENCE_EXACT',
      len(records),'batches',total_windows,'windows',total_ids,'IDs',total_pairs,'DTW pairs',
      total_probs,'source probability rows',total_intervals,'silence intervals',total_words,'restored/adjusted words; no subtitle export',flush=True)
