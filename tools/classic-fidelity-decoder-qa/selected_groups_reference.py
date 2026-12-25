"""Use the pinned upstream Semantic/FireRed group selection, named Whisper Tiny and actual
WhisperProASR/SRTStitcher methods. Reference outputs are ephemeral, not Kotlin inputs."""
import ast, datetime, hashlib, importlib.util, os, sys, tempfile, zlib
from pathlib import Path
import numpy as np
import torch
import srt
from group_timeline_reference import FILES, b64, methods
from wordpost_reference import check_source

def main(source, checkpoint, upstream, fixtures, out):
    sys.path.insert(0,str(source))
    import whisper
    assert Path(whisper.__file__).resolve().parent==(source/'whisper').resolve()
    check_source(source)
    for path,digest in FILES.items(): assert hashlib.sha256((upstream/path).read_bytes()).hexdigest()==digest,path
    assert hashlib.sha256(Path(srt.__file__).read_bytes()).hexdigest()=='26c30c92f3b6624d6f135a2cef0f3065a969a6ccd6eb49b3ff42f20d1319dd3c'
    assert hashlib.sha256(checkpoint.read_bytes()).hexdigest()=='65147644a518d12f04e32d6f3b26facc3f8dd46e5390956a9424a650c0ce22b9'
    assert hashlib.sha256((fixtures/'neutral-long-silence/source.f32').read_bytes()).hexdigest()=='a896ff28f8f8595f1fadd6fc9022d2abfcefab30e8725a6239e7080cc5c7fd0a'
    spec=importlib.util.spec_from_file_location('qa_filters',upstream/'modules/segment_filters.py')
    mod=importlib.util.module_from_spec(spec);sys.modules[spec.name]=mod;spec.loader.exec_module(mod)
    W,cls=methods(upstream/'modules/whisper_pro_asr.py','WhisperProASR',
                  {'_transcribe_vad_group','_process_segments','_finalise','transcribe_to_srt'})
    S,_=methods(upstream/'modules/srt_stitching.py','SRTStitcher',{'stitch'})
    init=next(n for n in cls.body if isinstance(n,ast.FunctionDef) and n.name=='__init__')
    terms={a.targets[0].attr:ast.literal_eval(a.value) for a in ast.walk(init) if isinstance(a,ast.Assign) and
        len(a.targets)==1 and isinstance(a.targets[0],ast.Attribute) and a.targets[0].attr in {'suppress_high','suppress_low'}}
    torch.set_num_threads(1);torch.set_num_interop_threads(1)
    model=whisper.load_model('tiny',device='cpu',download_root=str(checkpoint.parent)).float().eval()
    rows=[]
    def put(*fields):rows.append('\t'.join(map(str,fields)))
    names=['neutral-9s','neutral-long-silence','neutral-multiscene-104s']
    if os.environ.get("STUDIO_FIDELITY_HELDOUT")=="1": names.append('neutral-heldout-94s')
    for name in names:
        d=fixtures/name
        with tempfile.TemporaryDirectory() as tmp:
            count=[0,0,0]; files=[]; by_scene=[];tmp=Path(tmp)
            put('CASE',name)
            for line in (d/'scenes.tsv').read_text().splitlines():
                i,start,end,first,last=line.split('\t');scene=d/('scene-'+i)
                w=W();w.suppress_low=terms['suppress_low'];w.suppress_high=terms['suppress_high']
                w._segment_filter=mod.SegmentFilterHelper(mod.SegmentFilterConfig(True,-1.,0.,False,1.6))
                w._filter_statistics={'logprob_filtered':0,'nonverbal_filtered':0};w._last_full_results=[]
                w._prepare_whisper_params=lambda:{};w.task='transcribe';w.whisper_params={'language':'ja'}
                pcm=np.fromfile(scene/'scene.f32','<f4');assert len(pcm)==int(last)-int(first)
                put('SCENE',i,start,end,first,last)
                tab=(scene/'AGGRESSIVE.tsv').read_text().rstrip('\n').split('\t')
                segs=[x.split(',') for x in tab[7].split(';')] if tab[7]!='-' else []
                groups=[x.split(',') for x in tab[8].split(';')] if tab[8]!='-' else []
                kept=[]
                for gi,(indexes,a,b,lo,hi,crc) in enumerate(groups):
                    spans=[{'start_sec':float(segs[k][0]),'end_sec':float(segs[k][1])} for k in map(int,indexes.split('.'))]
                    put('GROUP',a,b,lo,hi,crc)
                    def infer(view,_):
                        buf=view.astype('<f4',copy=False).tobytes()
                        assert f'{zlib.crc32(buf):08x}'==crc and len(view)==int(hi)-int(lo)
                        probe=(name=='neutral-multiscene-104s' and i=='2' and gi==0)
                        from contextlib import nullcontext
                        from multiscene_probe import observe_first_window, capture
                        with torch.inference_mode(), (observe_first_window(model) if probe else nullcontext()) as observed:
                            result=model.transcribe(view,language='ja',task='transcribe',word_timestamps=True,
                                condition_on_previous_text=False,temperature=(0.0,),beam_size=2,patience=1.0,fp16=False,
                                max_initial_timestamp=0.0,no_speech_threshold=.72,logprob_threshold=-1.,
                                compression_ratio_threshold=2.2,verbose=None)
                        if probe: capture(model,view,observed,out.parent/'multiscene-probe')
                        for s in result['segments']:
                            put('RAW',s['id'],s['seek'],s['start'],s['end'],s['avg_logprob'],b64(s['text']),
                                ','.join(map(str,s['tokens'])) or '-',len(s['words']))
                            for word in s['words']:put('WORD',word['start'],word['end'],word['probability'],b64(word['word']))
                            count[1]+=1;count[2]+=len(s['words'])
                        return result
                    w._run_whisper_with_fallback=infer
                    kept.extend(w._transcribe_vad_group(pcm,16000,spans));count[0]+=1;put('ENDGROUP')
                assert len(w._last_full_results)==len(groups)
                for s in kept:put('KEEP',s['start'],s['end'],s['avg_logprob'],b64(s['text']))
                put('FILTERS',*w._filter_statistics.values())
                by_scene.append((len(groups),len(kept)))
                result=w._finalise(kept);w.transcribe=lambda *args,**kwargs:result
                p=tmp/f'{i}.srt'; w.transcribe_to_srt('neutral.wav',p);files.append((p,float(start)))
            stitched=tmp/'all.srt';S().stitch(files,stitched); cues=list(srt.parse(stitched.read_text()))
            for s in cues:put('CUE',s.start//datetime.timedelta(milliseconds=1),s.end//datetime.timedelta(milliseconds=1),b64(s.content))
            assert count[0]>0 and count[2]>0 and cues
            if name=='neutral-multiscene-104s':
                # Measured reference ASR offsets include the vendor's sound-onset padding;
                # these are assertions on detector OUTPUT, never segmentation input.
                assert [t for _,t in files]==[0.,36.064,67.554],files
                assert by_scene[0][0]>0 and by_scene[0][1]>0 and by_scene[1]==(0,0) and by_scene[2][0]>0 and by_scene[2][1]>0,by_scene
                first_end=datetime.timedelta(seconds=36.51); late_start=datetime.timedelta(seconds=67.554)
                assert any(c.end<=first_end for c in cues) and any(c.start>=late_start for c in cues)
                assert all(c.end<=first_end or c.start>=late_start for c in cues),'Cue in the silent middle'
                print('UPSTREAM_MULTISCENE source_seconds=104 groups_kept_per_scene=',by_scene,'source_CUE_ms=',[(c.start//datetime.timedelta(milliseconds=1),c.end//datetime.timedelta(milliseconds=1)) for c in cues],flush=True)
            elif name=='neutral-heldout-94s':
                # Multi-scene, non-silent output on both sides of the unforced speaker change.
                assert [t for _,t in files]==[0.,53.504] and len(by_scene)==2 and all(g>0 and k>0 for g,k in by_scene),by_scene
                assert any(c.end<=datetime.timedelta(seconds=53.664) for c in cues)
                assert any(c.start>=datetime.timedelta(seconds=53.664) for c in cues)
                print('UPSTREAM_HELDOUT groups_kept_per_scene=',by_scene,'source_CUE_ms=',[(c.start//datetime.timedelta(milliseconds=1),c.end//datetime.timedelta(milliseconds=1)) for c in cues],flush=True)
            else:
                expected=(1,2) if name=='neutral-9s' else (1,8)
                assert (len(files),count[0])==expected,(name,len(files),count[0])
                if name=='neutral-long-silence':assert any(s.start>=datetime.timedelta(seconds=45) for s in cues)
            print('SELECTED_REFERENCE',name,'scenes/groups/raw/words/cues',len(files),*count,len(cues),flush=True)
            put('END')
    out.write_text('\n'.join(rows)+'\n')
if __name__=='__main__':main(*map(Path,sys.argv[1:]))
