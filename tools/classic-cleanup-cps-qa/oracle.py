"""Original CPS stage oracle on real raw SRT parsing, plus generated edge cases."""
import ast,base64,hashlib,logging,random,subprocess,sys
from dataclasses import dataclass
from pathlib import Path
from tempfile import TemporaryDirectory
from types import SimpleNamespace
import pysrt

src,constant,wrapper=map(Path,sys.argv[1:4])
def tree(path,sha):
    b=path.read_bytes()
    assert hashlib.sha1(f"blob {len(b)}".encode()+bytes(1)+b).hexdigest()==sha
    return ast.parse(b)
a=tree(src,"5b02a6974208c7ca3c05101233f790dc2ac69bec")
c=tree(constant,"67b713f90069a4b1943e398400bd74eec6de41d9")
w=tree(wrapper,"7c4cd03c1a62f0d995c91bb23d8f00807a8672c4")
def find(t,n,k=ast.FunctionDef):
    return next(x for x in ast.walk(t) if isinstance(x,k) and x.name==n)
def source(t,n): return ast.unparse(find(t,n))
for t,n,need in (
    (w,"_process_cjk",["self.cjk_sanitizer.process","filter_srt_file"]),
    (a,"process",["_process_content_cleaning","adjust_timings_content_aware","_renumber_subtitles","_save_srt"]),
    (a,"_process_content_cleaning",["_deduplicate_sequential_lines","remove_hallucinations","clean_repetitions","_HAS_LINGUISTIC_CONTENT","_remove_abnormally_fast_subs"])):
    q=source(t,n)
    positions=[q.index(x) for x in need]
    assert positions==sorted(positions)
env={"pysrt":pysrt,"logger":logging.getLogger("qa"),"dataclass":dataclass}
for n,t,k in [("TimingConstants",c,ast.ClassDef),("_remove_abnormally_fast_subs",a,ast.FunctionDef)]:
    x=find(t,n,k)
    exec(compile(ast.Module(body=[x],type_ignores=[]),"<pinned oracle>","exec",flags=0x1000000,dont_inherit=True),env)
timing=env["TimingConstants"]()
assert (timing.MIN_SAFE_CPS,timing.MAX_SAFE_CPS,timing.MIN_TEXT_LENGTH_FOR_CPS_CHECK)==(1.0,30.0,1)
def classify(items):
    drops={}
    def record(item,idx,reason,category):
        assert category=="content_cleaning_cps"
        drops[idx]="FAST" if reason.startswith("abnormally_fast") else "SLOW_SHORT"
    ctx=SimpleNamespace(constants={"timing":timing},_record_removal=record)
    got=env["_remove_abnormally_fast_subs"](ctx,items)
    assert [x.index for x in got]==[x.index for x in items if x.index not in drops]
    return [drops.get(x.index,"KEEP") for x in items]

fixed=["図書館", "図書館です", "<i>明日</i>\n晴れ", "𝄞晴", "\u0085\u00a0雨\u3000",
       "晴\r雨", "雨\n晴\t雪", "<b><i></i></b>", "今日 <> 雨", "<i\n>晴", "光る", "鳥"]
fixed=[(x,d) for x in fixed for d in (-1,0,1,33,100,999,1000,1001,3000,4000,4001,5000)]
rng=random.Random(77)
more=[("".join(rng.choices(["晴","雨","本","音","𠮷","𝄞","🍎","\u202f","\u001c","\n","\r","  ","<i>","</i>",">"],k=rng.randrange(0,22))),
       rng.randrange(1,9000)) for _ in range(2600)]
items=[pysrt.SubRipItem(index=i+1,start=1000,end=1000+ms,text=x) for i,(x,ms) in enumerate(fixed+more)]
with TemporaryDirectory() as path:
    p=Path(path)/"source.srt"
    raw=("1\n00:00:00,000 --> 00:00:00,050\n図書館\n\n"
         "2\n00:00:01,000 --> 00:00:06,000\n<i>明日</i>\n晴れ\n\n"
         "3\n00:00:07,000 --> 00:00:10,000\n図書館です\n").encode()
    p.write_bytes(raw)
    raw_items=list(pysrt.open(str(p),encoding="utf-8"))
    assert classify(raw_items)==["FAST","SLOW_SHORT","KEEP"] and p.read_bytes()==raw
    for i,sub in enumerate(raw_items,len(items)+1):
        sub.index=i
        items.append(sub)
def line(x):
    return f"{x.duration.ordinal} "+base64.b64encode(x.text.encode()).decode()
oracle=classify(items)
run=subprocess.run(sys.argv[4:],input="\n".join(map(line,items))+"\n",capture_output=True,text=True,check=True)
got=run.stdout.splitlines()
assert got==oracle, next((i for i,(a,b) in enumerate(zip(got,oracle)) if a!=b),len(got))
print("CPS_EXACT", len(got),*(got.count(s) for s in ("KEEP","FAST","SLOW_SHORT")))
