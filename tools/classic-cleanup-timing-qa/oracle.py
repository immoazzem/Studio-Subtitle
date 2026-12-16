"""Pinned real live Japanese adjuster differential; no output captions are printed."""
import ast,base64,hashlib,logging,random,subprocess,sys
from dataclasses import dataclass,field
from pathlib import Path
from types import SimpleNamespace
import pysrt

adjuster,constants,wrapper=map(Path,sys.argv[1:4])
def tree(path,digest):
    b=path.read_bytes()
    assert hashlib.sha1(f"blob {len(b)}".encode()+bytes(1)+b).hexdigest()==digest
    return ast.parse(b)
def put(t,name,kind,env):
    n=next(n for n in ast.walk(t) if isinstance(n,kind) and n.name==name)
    exec(compile(ast.Module(body=[n],type_ignores=[]),"<pinned oracle>","exec",
         flags=0x1000000,dont_inherit=True),env)
    return env[name]
a=tree(adjuster,"5b6b5b2b6bb5ffb0217a51a54b59530f530e755d")
c=tree(constants,"67b713f90069a4b1943e398400bd74eec6de41d9")
w=tree(wrapper,"7c4cd03c1a62f0d995c91bb23d8f00807a8672c4")
logger=logging.getLogger("timing_qa")
ctx=dict(logger=logger,dataclass=dataclass,field=field,pysrt=pysrt)
timing=put(c,"TimingConstants",ast.ClassDef,ctx)()
cross=put(c,"CrossSubtitleConstants",ast.ClassDef,ctx)()
# Execute the real wrapper constructor only to obtain its actual Japanese timing overrides.
wc=dict(logger=logger,SanitizationConfig=SimpleNamespace,
        SubtitleSanitizer=lambda config:SimpleNamespace(config=config))
put(w,"normalize_language_code",ast.FunctionDef,wc)
config=put(w,"SRTPostProcessor",ast.ClassDef,wc)("ja").cjk_sanitizer.config
assert (config.min_subtitle_duration,config.max_subtitle_duration)==(.5,7.0)
timing.MIN_SUBTITLE_DURATION=config.min_subtitle_duration
timing.MAX_SUBTITLE_DURATION=config.max_subtitle_duration
ref=put(a,"TimingAdjuster",ast.ClassDef,ctx)(timing,cross,"ja")
def row(i,a,b,t,p=""):
    return pysrt.SubRipItem(index=i,start=a,end=b,text=t,position=p)
cases=[
    ([],[]),
    ([row(11,100,1100,"お知らせです")],[row(11,100,14000,"雪")]),  # A beats C/B/D.
    ([row(10,100,800,"雪")],[row(10,100,14000,"雪")]),  # C beats B/D.
    ([row(9,100,14000,"雪")],[row(9,100,14000,"雪")]), # B beats D.
    ([row(8,0,3000,"雪\n雪")],[row(8,0,3001,"雪\n雪")]), # D counts internal LF.
    ([row(7,100,1000,"古い新聞紙"),row(7,100,2000,"雪")],
     [row(7,100,2000,"雪","X1:5"),row(29,20,15000,"未知","X1:4")]), # last index wins, orphan untouched.
    ([row(4,10,800,"甲"),row(5,100,850,"乙")],
     [row(5,100,850,"乙","X1:10"),row(4,10,800,"甲","X2:20")]), # Overlaps + input order retained.
    ([row(3,0,200,"晴れる")],[row(3,0,50,"𠮷")]), # Truncate/clamp.
    ([row(2,0,250,"甲"*10)],[row(2,0,500,"甲"*7)]), # Equality A=.3/C=250 both retain.
    ([row(6,0,12000,"景色"*10)],[row(6,0,12000,"景色"*10)]), # Equality B=12.
]
raw="5\n00:00:01,000 --> 00:00:02,000\n明日の天気です\n\n9\n00:00:01,800 --> 00:00:02,800\n晴れです\n"
cases.append((list(pysrt.from_string(raw)),[row(9,1800,2800,"晴れです"),row(5,1000,2000,"天気")]))
rng=random.Random(662)
text=["雪","あした","図書館","\u0085雨\u3000","<b>晴</b>","紙\n雲","𠮷𠮷","一"*22,"","   ","緑"*61]
for _ in range(500):
    o=[];m=[]
    for i in range(rng.randrange(1,10)):
        idx=rng.randrange(1,9)
        start=rng.randrange(0,2000)
        duration=rng.choice([0,1,250,251,999,1000,12000,12001,rng.randrange(1,17000)])
        x=rng.choice(text)
        o.append(row(idx,start,start+duration,x,"X1:3"))
        m.append(row(idx,start,start+duration+rng.choice([0,0,250,251,-1]),rng.choice(text),"X1:5"))
    cases.append((o,m[::-1]))

def enc(x): return base64.b64encode(x.encode()).decode()
def line(r): return f"{r.index} {r.start.ordinal} {r.end.ordinal} {enc(r.text)} {enc(r.position)}"
want=[]; feed=[]; reasons={}; count=0
for orig,mod in cases:
    feed.append(f"{len(orig)} {len(mod)}")
    feed.extend(map(line,orig+mod))
    output,edits=ref.adjust_timings_content_aware(orig,mod)
    want.append(f"{len(output)} {len(edits)}")
    want+=list(map(line,output))
    count+=len(output)
    for e in edits:
        reasons[e["reason"]]=reasons.get(e["reason"],0)+1
        want.append(f'{e["subtitle_index"]} {e["reason"]} {e["original_start"].ordinal} {e["new_start"].ordinal} {e["end_timestamp"].ordinal}')
assert len(reasons)==4
got=subprocess.run(sys.argv[4:],input="\n".join(feed)+"\n",text=True,capture_output=True,check=True).stdout.splitlines()
assert got==want,next((i for i,(x,y) in enumerate(zip(got,want)) if x!=y),(len(got),len(want)))
print("TIMING_EXACT",len(cases),count,reasons)
