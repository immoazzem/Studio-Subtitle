#!/usr/bin/env python3
"""Independent pinned Japanese dialogue phases 3, 4, 5 only.
Does not run or replace upstream's defective phase 2.5 or phase 6.
"""
import ast,base64,random,sys
from pathlib import Path
from generate_japanese_dialogue_prefix_cases import japanese_namespace
from generate_default_regroup_cases import new_result

def middle_namespace(directory):
    ns,logs=japanese_namespace(directory)
    tree=ast.parse((directory/"result.py").read_bytes())
    def get(name):return next(x for x in tree.body if getattr(x,"name",None)==name)
    for cls,names in (
      ("WordTiming",{"lock_left","lock_right","lock_both"}),
      ("Segment",{"left_locked","right_locked","lock_left","lock_right","lock_both","get_duration_indices","_get_special_period_indices"}),
      ("WhisperResult",{"lock","get_locked_indices","get_gaps","get_gap_indices","get_punctuation_indices","merge_by_gap","merge_by_punctuation","split_by_duration"})):
        typ=ns[cls]
        body=[x for x in get(cls).body if getattr(x,"name",None) in names]
        assert {x.name for x in body}==names
        local={};exec(compile(ast.Module(body=body,type_ignores=[]),"pinned stable-ts middle methods","exec"),ns,local)
        for name in names:setattr(typ,name,local[name])
    module=ast.parse((directory/"whisperjav_japanese_postprocessor.py").read_bytes())
    cls=next(x for x in module.body if getattr(x,"name",None)=="JapanesePostProcessor")
    method=next(x for x in cls.body if getattr(x,"name",None)=="_apply_processing_passes")
    statements=[]
    for x in method.body:
        if isinstance(x,ast.For):
            assert ast.unparse(x.iter)=="self.ling.conversational_verbal_endings"
            statements.append(x)
        elif isinstance(x,ast.Expr) and isinstance(x.value,ast.Call) and isinstance(x.value.func,ast.Attribute):
            if x.value.func.attr in ("lock","merge_by_punctuation","merge_by_gap","split_by_length","split_by_duration"):
                statements.append(x)
    assert len(statements)==11
    ns["middle_calls"]=[compile(ast.Module(body=[x],type_ignores=[]),"actual pinned middle call","exec") for x in statements]
    return ns

def snapshot(result):
    return [[dict(word=w.word,tokens=list(w.tokens),start=float(w.start),end=float(w.end),probability=float(w.probability),
                 left=bool(w.left_locked),right=bool(w.right_locked)) for w in s.words] for s in result.segments]

def expected(ns,segments):
    self=ns["JapanesePostProcessor"]()
    result=new_result(ns,segments)
    result.ignore_special_periods()
    params=self.PRESETS["default"]
    stages=[snapshot(result)]
    for call in ns["middle_calls"]:
        exec(call,ns,dict(self=self,result=result,params=params))
        stages.append(snapshot(result))
    return stages

def encode(segments):
    return "/".join(";".join(",".join([base64.b64encode(w["word"].encode("utf-8")).decode("ascii"),
           ".".join(map(str,w["tokens"])),repr(w["start"]),repr(w["end"]),repr(w["probability"]),
           str(int(w["left"])),str(int(w["right"]))]) for w in seg) for seg in segments)

def cases():
    rng=random.Random(37912)
    alphabet=["「はじめ"," 『引用","終わり」","おわり』 ","本文","です","です ","ますね","だよ","そや","かな","の",
        "じゃん","かしら","わけ","何？","食べてる","行ってる","てる ","違う","ちゃう","どく","んない","うう",
        "ああ","はあ","んっ","、","，","本文、","，先頭",",Hello","Hello,","まだ","A.","U.S.","1.",
        "話しています","日本語の長い文章テスト","🌱語","かなり長い語句","今","次","そこ","短い","語"]
    for i in range(128):
        wid=1;t=0.;segments=[]
        for j in range(rng.randrange(1,9)):
            words=[]
            count=rng.randrange(1,22) if i%3 else rng.randrange(1,40)
            if i==0:count=18
            for k in range(count):
                t=round(t+rng.choice([0.,0.,.05,.299,.3,.301,.49,.7]),3)
                dur=.5 if i==0 else rng.choice([0.,.01,.08,.1,.13,.5,.9,1.25,2.0])
                end=round(t+dur,3)
                text=rng.choice(alphabet)
                if i%7==0:text=rng.choice(["字","語","本","文","、"])
                words.append(dict(word=text,tokens=[wid],start=t,end=end,probability=.875))
                wid+=1;t=end
            segments.append(words)
        yield f"jp-middle-{i:03d}",segments

def main():
    ns=middle_namespace(Path(sys.argv[1]))
    lines=["# independent middle / raw, five lock calls, custom conversational locks, expression locks, punctuation merge, gap merge, length split, duration split"]
    for name,segments in cases():lines.append("\t".join([name,*map(encode,expected(ns,segments))]))
    Path(sys.argv[2]).write_text("\n".join(lines)+"\n",encoding="utf-8")
    print("Pinned Japanese independent middle cases:",len(lines)-1)
if __name__=="__main__":main()
