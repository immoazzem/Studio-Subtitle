#!/usr/bin/env python3
"""Actual pinned default stable-ts regroup method oracle; pure word timings, no ASR."""
import ast,base64,hashlib,random,re,sys
from pathlib import Path
from typing import Callable
from generate_stable_timeline_cases import load

def regroup_namespace(directory):
    ns=load(directory)
    ns.update(re=re,Callable=Callable)
    root=directory/"stable_root_utils.py"
    assert hashlib.sha256(root.read_bytes()).hexdigest()=="be6f8da6b86e18ad335f01f40214e6ecf408d1c39f7dae3d1b156b83726bd101"
    tree=ast.parse((directory/"result.py").read_bytes())
    def get(name):return next(x for x in tree.body if getattr(x,"name",None)==name)
    def cls(name,methods):
        c=get(name)
        c.body=[x for x in c.body if getattr(x,"name",None) in methods]
        return c
    parse=next(x for x in ast.parse(root.read_bytes()).body if getattr(x,"name",None)=="str_to_valid_type")
    word=cls("WordTiming",{"__init__","__len__","copy","round","start","end","duration","clamp_max","suppress_silence"})
    segment=cls("Segment",{"__init__","__getitem__","copy","round","start","end","has_words","ori_has_words","text","tokens",
       "duration","char_count","reassign_ids","get_locked_indices","get_gaps","get_gap_indices","get_punctuation_indices",
       "_get_even_split_indices","get_length_indices","split","suppress_silence"})
    result=cls("WhisperResult",{"has_words","all_words","all_words_or_segments","force_order","reassign_ids","remove_no_word_segments",
       "_remove_special_period_indices","_split_segments","_update_history","ignore_special_periods","split_by_gap",
       "split_by_punctuation","split_by_length","clamp_max","regroup","parse_regroup_algo"})
    exec(compile(ast.Module(body=[parse,word,segment,result],type_ignores=[]),"actual pinned regroup AST","exec"),ns)
    # parse_regroup_algo creates a method map even for unused custom operations.
    # We run only default algorithm. Any accidental custom execution must fail.
    def unused(*args,**kwargs):raise AssertionError("unexpected custom operation")
    for name in ("split_by_duration","merge_by_gap","merge_by_punctuation","merge_all_segments","unlock_all_segments",
        "lock","remove_word","remove_segment","remove_repetition","remove_words_by_str","fill_in_gaps","pad",
        "adjust_gaps","convert_to_segment_level","custom_operation"):
        setattr(ns["WhisperResult"],name,unused)
    return ns

def new_result(ns,segments):
    result=ns["WhisperResult"]()
    result.segments=[ns["Segment"](words=words,ignore_unused_args=True) for words in segments]
    result._regroup_history="";result._ignore_special_periods=False
    result.reassign_ids()
    return result

def source_words(result):
    return [[dict(word=w.word,tokens=list(w.tokens),start=float(w.start),end=float(w.end),probability=float(w.probability))
             for w in s.words] for s in result.segments]

def default_stages(ns,segments):
    result=new_result(ns,segments)
    out=[source_words(result)]
    calls=result.parse_regroup_algo("da",False)
    assert [method.__name__ for method,kwargs,msg in calls]==["ignore_special_periods","clamp_max","split_by_punctuation",
        "split_by_gap","split_by_punctuation","split_by_length","clamp_max"]
    assert [kw for _,kw,_ in calls]==[{}, {}, {"punctuation":[["."," "],"。","?","？"]},
        {"max_gap":.5},{"punctuation":[[","," "],"，"],"min_chars":50},{"max_chars":70},{}]
    for i,(method,kwargs,msg) in enumerate(calls):
        method(**kwargs)
        if i>0:out.append(source_words(result))
    other=new_result(ns,segments);other.regroup(True)
    assert source_words(other)==out[-1]
    return out

def encode(segments):
    return "/".join(";".join(",".join([base64.b64encode(w["word"].encode("utf-8")).decode("ascii"),
        ".".join(map(str,w["tokens"])),repr(w["start"]),repr(w["end"]),repr(w["probability"])]) for w in words) for words in segments)

def cases():
    rng=random.Random(85543)
    alphabet=["の","言葉","です。","？","、","ので，","，が","A.","U.S.","Mr.","1.","え？",
          "ABCX.","a."," question?"," another"," sentence."," hello,"," start","…","見た","🎤語",
          "長い文字列で語句を表現する","すごく長い","😴","」","。次"]
    for i in range(160):
        t=0.;wid=1;segs=[]
        n=(1 if i%7==0 else rng.randrange(1,4))
        for _ in range(n):
            words=[]
            for j in range(rng.randrange(1,90) if i%3==0 else rng.randrange(1,23)):
                t=round(t+rng.choice([0.,.13,.5,.501,.72]),3)
                end=round(t+rng.choice([0.,.01,.08,.1,.13,.14,.19,.2,.31,.5,1.1,1.7]),3)
                words.append(dict(word=rng.choice(alphabet),tokens=[wid],start=t,end=end,probability=.875))
                wid+=1;t=end
            segs.append(words)
        yield f"regroup-{i:03d}",segs

def main():
    ns=regroup_namespace(Path(sys.argv[1]))
    lines=["# case / stable-ts default regroup stages after initial, clamp, punctuation, gap, comma, length, clamp"]
    for name,segments in cases():
        lines.append("\t".join([name,*map(encode,default_stages(ns,segments))]))
    Path(sys.argv[2]).write_text("\n".join(lines)+"\n",encoding="utf-8")
    print("Pinned default regroup cases:",len(lines)-1)
if __name__=="__main__":main()
