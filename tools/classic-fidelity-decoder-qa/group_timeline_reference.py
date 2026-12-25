"""Pinned WhisperJAV method differential, not a reimplementation of the selection/clock oracle."""
import argparse, ast, base64, copy, datetime, hashlib, importlib.util, logging, random, sys, tempfile
from pathlib import Path
import srt
PIN='18d29a5c5a0bd01391ac41a3aaa1e48c47f9798c'
FILES={'modules/whisper_pro_asr.py':'1152730b29dca28db6573df1b78b1115d7b655336c76bd5d632fd636dc0fc433',
       'modules/segment_filters.py':'8ed262d3a22653a8a6cd265a08f589d9bbbb688d7b6502884e86af01f36c2b35',
       'modules/srt_stitching.py':'5735ef396ecf6068bc77c0d3c55942f42f5bd80dcf3cb0cf2000018fa9980927',
       'pipelines/fidelity_pipeline.py':'9a5fea53b3d486e0adf2f497b23f67376c942f5de1dff5dd6e4fd3e19c2b64e5'}
def b64(x):return base64.b64encode(x.encode()).decode() or '-'
def methods(path,classname,names):
    cls=next(x for x in ast.parse(path.read_text()).body if isinstance(x,ast.ClassDef) and x.name==classname)
    funcs=[x for x in cls.body if isinstance(x,ast.FunctionDef) and x.name in names];assert len(funcs)==len(names)
    env=dict(logger=logging.getLogger('qa'),logging=logging,datetime=datetime,timedelta=datetime.timedelta,Path=Path,srt=srt)
    code=compile('from __future__ import annotations\n'+'\n'.join(ast.unparse(x) for x in funcs),str(path),'exec')
    exec(code,env);return type(classname,(),{x.name:env[x.name] for x in funcs}),cls
def run(src,out,actual=None,pcm=None):
    for p,d in FILES.items():assert hashlib.sha256((src/p).read_bytes()).hexdigest()==d,p
    assert hashlib.sha256(Path(srt.__file__).read_bytes()).hexdigest()=='26c30c92f3b6624d6f135a2cef0f3065a969a6ccd6eb49b3ff42f20d1319dd3c'
    spec=importlib.util.spec_from_file_location('qa_segment_filters',src/'modules/segment_filters.py')
    mod=importlib.util.module_from_spec(spec);sys.modules[spec.name]=mod;spec.loader.exec_module(mod)
    W,cls=methods(src/'modules/whisper_pro_asr.py','WhisperProASR',{'_transcribe_vad_group','_process_segments','_finalise','transcribe_to_srt'})
    S,_=methods(src/'modules/srt_stitching.py','SRTStitcher',{'stitch'})
    init=next(x for x in cls.body if isinstance(x,ast.FunctionDef) and x.name=='__init__')
    terms={a.targets[0].attr:ast.literal_eval(a.value) for a in ast.walk(init) if isinstance(a,ast.Assign)
        and len(a.targets)==1 and isinstance(a.targets[0],ast.Attribute) and a.targets[0].attr in {'suppress_high','suppress_low'}}
    rows=[];stats=[0,0,0,0,0];rng=random.Random(4296)
    def put(*x):rows.append('\t'.join(map(str,x)))
    choice=['','  ','  音声です。　','Thank you Thank you 視聴 Thanks for','提供します','[MuSiC]','♫!','喘ぎ声','あぁ','aaaaaaaa','えー','Hello','thank you','musicology','\u0085資料\u001d','読んで\n\n話す','A🐈','[ ]','ご視聴ありがとうございました','スポンサー','字幕作成者','音声です。']
    settings=[(True,-1.0,0.,False,1.6),(False,-1.,.1,True,1.6),(True,None,0.,True,1.6),(True,-1.,.25,True,0.),(True,-1.,-.2,True,-1.)]
    def raw(i):
        a=rng.choice([-.4,0.,.00125,.0000005,.0175,.0115,.28,1.6257,2.992,4.00047])
        b=a+rng.choice([-.25,0.,.00000025,.000002,.00014,.4,1.6,1.60001,2.])
        r=dict(start=a,end=b,text=rng.choice(choice),avg_logprob=rng.choice([0.,-.7,-.95,-1.,-1.0000001,-1.25,-1.26]),words=[{'word':'raw','start':a,'end':b}])
        for j,k in [(31,'text'),(23,'avg_logprob'),(19,'end'),(41,'start')]:
            if (i+1)%j==0:r.pop(k)
        return r
    with tempfile.TemporaryDirectory() as temp:
        temp=Path(temp)
        for n in range(61 if actual is not None else 60):
            real=n==60; cfg=settings[0 if real else n%len(settings)]
            put('CASE',n,int(cfg[0]),'null' if cfg[1] is None else cfg[1],cfg[2],int(cfg[3]),cfg[4])
            scene_offsets=[12.345] if real else [2.674,.00175,2.674];files=[]
            for j,offset in enumerate(scene_offsets):
                w=W();w.suppress_low=terms['suppress_low'];w.suppress_high=terms['suppress_high'];w._segment_filter=mod.SegmentFilterHelper(mod.SegmentFilterConfig(*cfg))
                w._filter_statistics={'logprob_filtered':0,'nonverbal_filtered':0};w._last_full_results=[];w._prepare_whisper_params=lambda:{}
                w.task='transcribe';w.whisper_params={'language':'ja'};allkept=[]
                size=691123 if real else 160000;put('SCENE',offset,size)
                scene=range(size)
                if real:
                    import array
                    scene=array.array('f',[0.0])*size;orig=array.array('f');orig.frombytes(pcm);scene[2000:2000+len(orig)]=orig
                for g in range(1 if real else 2):
                    first=.125047 if real else rng.choice([0.,.001099,.04175,.0312504,.25])
                    last=first+(43.05 if real else 6.0)
                    spans=[{'start_sec':first,'end_sec':first+.01},{'start_sec':last-.05,'end_sec':last}]
                    if not real and ((n+j+g)%19==0):spans=[]
                    segments=actual['segments'] if real else [raw(n*60+j*20+g*10+k) for k in range(11)]
                    calls=[]
                    def infer(view,_):
                        if real:assert view.tobytes()==pcm
                        else:assert view==scene[int(first*16000):int(last*16000)]
                        calls.append(1);return {'segments':segments}
                    w._run_whisper_with_fallback=infer
                    before=copy.deepcopy(segments)
                    lp,nv=w._filter_statistics.values();snap=len(w._last_full_results)
                    kept=w._transcribe_vad_group(scene,16000,spans)
                    assert len(calls)==bool(spans) and segments==before
                    if spans:
                        assert w._last_full_results[snap]['result']['segments'] is segments
                        assert w._last_full_results[snap]['group_start_sec']==first
                    put('GROUP',first,last,int(bool(spans)),int(first*16000) if spans else -1,int(last*16000) if spans else -1)
                    if not real:
                        for s in segments:put('RAW',s.get('start',0),s.get('end',0),s.get('avg_logprob',0),b64(s.get('text','')))
                    for s in kept:
                        assert set(s)=={'start','end','text','avg_logprob'}
                        put('KEEP',s['start'],s['end'],s['avg_logprob'],b64(s['text']))
                    put('COUNTS',w._filter_statistics['logprob_filtered']-lp,w._filter_statistics['nonverbal_filtered']-nv)
                    allkept.extend(kept);stats[0]+=1;stats[1]+=len(segments) if spans else 0;stats[2]+=len(kept)
                    stats[3]+=w._filter_statistics['logprob_filtered']-lp;stats[4]+=w._filter_statistics['nonverbal_filtered']-nv
                result=w._finalise(allkept);assert result['text']==' '.join(s['text'] for s in allkept)
                w.transcribe=lambda *a,**kw:result
                p=temp/f'scene-{j}.srt';w.transcribe_to_srt('neutral.wav',p);files.append((p,offset));put('ENDSCENE')
            stitched=temp/'stitched.srt';S().stitch(files,stitched)
            for s in srt.parse(stitched.read_text()):put('CUE',s.start//datetime.timedelta(milliseconds=1),s.end//datetime.timedelta(milliseconds=1),b64(s.content))
            put('END')
    out.write_text('\n'.join(rows)+'\n',encoding='utf-8')
    print('PINNED_FIDELITY_WRAPPER',PIN,'groups/raw/kept/logprob/nonverbal',stats,'actual neutral Tiny',actual is not None,flush=True)
if __name__=='__main__':
    ap=argparse.ArgumentParser();ap.add_argument('source',type=Path);ap.add_argument('output',type=Path);a=ap.parse_args()
    run(a.source,a.output)
