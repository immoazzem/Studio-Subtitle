#!/usr/bin/env python3
"""Pinned stable-ts segment-only SRT formatter oracle; synthetic words only, no export."""
import ast,base64,hashlib,os,random,sys
from copy import deepcopy
from pathlib import Path
from generate_japanese_dialogue_middle_cases import middle_namespace
from generate_default_regroup_cases import new_result,source_words,encode

def formatter_namespace(directory):
    ns=middle_namespace(directory)
    ns.update(deepcopy=deepcopy,os=os)
    tree=ast.parse((directory/"result.py").read_bytes())
    def get(name):return next(x for x in tree.body if getattr(x,"name",None)==name)
    for cls,names in (
      ("WordTiming",{"__add__","__deepcopy__","to_dict"}),
      ("Segment",{"__deepcopy__","add_words","apply_min_dur","to_dict"}),
      ("WhisperResult",{"apply_min_dur","segments_to_dicts"})):
        typ=ns[cls]
        body=[x for x in get(cls).body if getattr(x,"name",None) in names];assert {x.name for x in body}==names
        local={};exec(compile(ast.Module(body=body,type_ignores=[]),"actual pinned SRT result methods","exec"),ns,local)
        for name in names:setattr(typ,name,local[name])
    utils=ast.parse((directory/"utils.py").read_bytes())
    body=[x for x in utils.body if getattr(x,"name",None) in {"valid_ts","is_ascending_sequence"}]
    exec(compile(ast.Module(body=body,type_ignores=[]),"pinned valid_ts","exec"),ns)
    p=directory/"stable_text_output.py"
    assert hashlib.sha256(p.read_bytes()).hexdigest()=="3b07b785f8090c429591fc9fc12bbdc7bc0ce1c0bfa1436b2a4df1229e1dc933"
    t=ast.parse(p.read_bytes())
    wanted={"_get_segments","finalize_text","sec2hhmmss","sec2vtt","sec2srt","segment2srtblock","_preprocess_args",
            "result_to_any","result_to_srt_vtt"}
    body=[x for x in t.body if getattr(x,"name",None) in wanted or isinstance(x,ast.Assign) and
          any(isinstance(k,ast.Name) and k.id=="SUPPORTED_FORMATS" for k in x.targets)]
    assert {x.name for x in body if hasattr(x,"name")}==wanted
    exec(compile(ast.Module(body=body,type_ignores=[]),"pinned stable-ts segment SRT text output","exec"),ns)
    return ns

def cases():
    rng=random.Random(1912)
    alphabet=["語"," こんにちは","本文です"," 質問","。","次","\n 行","\n  二行 ","　　 おはよう ","A", "🌱語","\u00a0言葉"]
    for n in range(120):
        sid=0;t=0.;segs=[]
        if n==0:yield "empty",[];continue
        if n==1:t=59.98
        if n==2:t=119.90
        for j in range(rng.randrange(1,7) if n>2 else 2):
            ws=[]
            count=rng.randrange(1,10) if n>2 else 2
            for _ in range(count):
                if n in (1,2):
                    start=t;end=min(120.,round(t+.019,3))
                else:
                    start=round(t+rng.choice([0.,.001,.005,.019,.02,.025,.08,.3]),3)
                    end=round(start+rng.choice([0.,.001,.003,.019,.02,.021,.03,.08,.13,.4]),3)
                sid+=1;t=end
                ws.append(dict(word=rng.choice(alphabet),tokens=[sid],start=start,end=end,probability=.875))
            segs.append(ws)
        yield f"srt-{n:03d}",segs

def main():
    ns=formatter_namespace(Path(sys.argv[1]))
    lines=["# case / original cue words / exact pinned stable-ts segment-level SRT bytes (base64)"]
    for name,segments in cases():
        result=new_result(ns,segments)
        before=source_words(result)
        # Exact public call used by WhisperJAV StableTSASR._save_to_srt; no filepath needed.
        text=ns["result_to_srt_vtt"](result,word_level=False,segment_level=True,strip=True)
        assert source_words(result)==before
        lines.append("\t".join([name,encode(before),base64.b64encode(text.encode()).decode()]))
    Path(sys.argv[2]).write_text("\n".join(lines)+"\n",encoding="utf-8")
    print("Pinned stable-ts segment-only SRT cases:",len(lines)-1)
if __name__=="__main__":main()
