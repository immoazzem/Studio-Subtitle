#!/usr/bin/env python3
"""Pinned WhisperJAV v1.10.4 Japanese dialogue prefix (passes 1 and 2) oracle."""
import ast,base64,hashlib,random,sys,traceback
from dataclasses import dataclass,field
from pathlib import Path
from types import SimpleNamespace
from typing import List,Optional
from generate_default_regroup_cases import regroup_namespace,new_result,source_words,encode

def japanese_namespace(directory):
    ns=regroup_namespace(directory)
    tree=ast.parse((directory/"result.py").read_bytes())
    def get(name):return next(x for x in tree.body if getattr(x,"name",None)==name)
    tops=[get(n) for n in ("_get_content","_store_content","_combine_attr")]
    exec(compile(ast.Module(body=tops,type_ignores=[]),"pinned stable-ts helpers","exec"),ns)
    for cls,names in (
      ("WordTiming",{"segment_id"}),
      ("Segment",{"add","word_count"}),
      ("WhisperResult",{"__getitem__","remove_word","remove_words_by_str","custom_operation","split_segment_by_index",
                        "_merge_segments","add_segments"})):
        typ=ns[cls]
        body=[x for x in get(cls).body if getattr(x,"name",None) in names]
        assert {x.name for x in body}==names
        local={}
        exec(compile(ast.Module(body=body,type_ignores=[]),"pinned additional stable-ts methods","exec"),ns,local)
        for name in names:setattr(typ,name,local[name])
    src=directory/"whisperjav_japanese_postprocessor.py"
    assert hashlib.sha256(src.read_bytes()).hexdigest()=="58e58f6f95e7eaac6e3626cc6003fbbd949d702f0ff68e14a0abe7bb9fa9cdcd"
    source=ast.parse(src.read_bytes())
    logs=[]
    logger=SimpleNamespace(debug=lambda message:logs.append(str(message)),warning=lambda message:logs.append(str(message)),error=lambda message:logs.append(str(message)))
    ns.update(dataclass=dataclass,field=field,stable_whisper=SimpleNamespace(WhisperResult=ns["WhisperResult"]),
              logger=logger,traceback=traceback)
    types=[x for x in source.body if getattr(x,"name",None) in ("JapaneseLinguisticSets","PresetParameters","JapanesePostProcessor")]
    exec(compile(ast.Module(body=types,type_ignores=[]),"pinned WhisperJAV v1.10.4 classes","exec"),ns)
    cls=types[-1]
    methods=next(x for x in cls.body if getattr(x,"name",None)=="_apply_processing_passes")
    # Run the actual first two calls from the public method, not a rewritten expectation.
    calls=[]
    for x in methods.body:
        if isinstance(x,ast.Expr) and isinstance(x.value,ast.Call) and isinstance(x.value.func,ast.Attribute):
            if x.value.func.attr in ("remove_words_by_str","_apply_hierarchical_splitting"):calls.append(x)
    assert len(calls)==2
    ns["prefix_calls"]=[compile(ast.Module(body=[x],type_ignores=[]),"pinned prefix call","exec") for x in calls]
    return ns,logs

def run_prefix(ns,segments):
    self=ns["JapanesePostProcessor"]()
    result=new_result(ns,segments)
    # This is Faster's real default-regroup continuation, not an unrelated Qwen input.
    result.ignore_special_periods()
    params=self.PRESETS["default"]
    original=source_words(result)
    exec(ns["prefix_calls"][0],ns,dict(self=self,result=result,params=params))
    sanitized=source_words(result)
    levels=[]
    def observe(method):
        def wrapper(*a,**k):
            r=method(*a,**k);levels.append(source_words(result));return r
        return wrapper
    result.custom_operation=observe(result.custom_operation)
    result.split_by_gap=observe(result.split_by_gap)
    exec(ns["prefix_calls"][1],ns,dict(self=self,result=result,params=params))
    assert len(levels)==(6 if result.has_words else 0)
    if not levels:levels=[[] for _ in range(6)]
    return [original,sanitized,*levels]

def cases():
    rng=random.Random(8771)
    alphabet=["あの"," ええと. ","あの。","えっと、","うん","はい!","そう？","ええ","えっ...","こう","なんか","まあ",
        "あっ","おはようございます","行きます","質問です","？","わよ","ですよ","のよ","かな","だね","見たね","ぞ","わ",
        "A.","U.S.","1.","！","こんにちは。","語句","日本語","」","『","』","語 ","…","次", " こんにちは",
        "です","でした","ました","ません","ましょう","でしょう","ください","ございます","🎤語","の"]
    for i in range(128):
        wid=1;t=0.;segments=[]
        for _ in range(rng.randrange(1,10)):
            words=[]
            for j in range(rng.randrange(1,16)):
                t=round(t+rng.choice([0.,.05,.249,.25,.251,.399,.4,.401,.599,.6,.601,1.2,1.201]),3)
                end=round(t+rng.choice([0.,.08,.13,.15,.3,.45]),3)
                wh=rng.choice(alphabet)
                if i%16==0:wh=rng.choice(["はい","あの","うん","なんか"])
                words.append(dict(word=wh,tokens=[wid],start=t,end=end,probability=.875))
                t=end;wid+=1
            segments.append(words)
        yield f"jp-prefix-{i:03d}",segments

def show_merge_source_gap(ns,logs):
    self=ns["JapanesePostProcessor"]()
    def single(text,i):
        return [dict(word=text,tokens=[i+1],start=float(i),end=float(i)+.2,probability=.875)]
    logs.clear()
    r=new_result(ns,[single("本文",0),single("よ",1)])
    self._merge_isolated_particles(r)
    assert [s.text for s in r.segments]==["本文","よ"]
    assert any("Merge failed" in l and "list index out of range" in l for l in logs),logs
    logs.clear()
    r=new_result(ns,[single("本文",0),single("よ",1),single("次の本文",2)])
    self._merge_isolated_particles(r)
    assert [s.text for s in r.segments]==["本文よ次の本文"]
    print("Pinned phase 2.5 upstream pair-index mismatch reproduced: last pair fails with caught IndexError; middle pair merges 3 segments.",flush=True)

def main():
    ns,logs=japanese_namespace(Path(sys.argv[1]))
    show_merge_source_gap(ns,logs)
    lines=["# case / raw / sanitize / punctuation / definite / strong+gap / soft+gap / pure-gap / long-gap"]
    for id,segments in cases():lines.append("\t".join([id,*map(encode,run_prefix(ns,segments))]))
    Path(sys.argv[2]).write_text("\n".join(lines)+"\n",encoding="utf-8")
    print("Pinned Japanese prefix cases:",len(lines)-1)
if __name__=="__main__":main()
