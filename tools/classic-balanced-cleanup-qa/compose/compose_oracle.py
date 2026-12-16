import ast,base64,logging,os,pathlib,random,subprocess,sys,tempfile,types
import pysrt
from whisperjav.modules import hallucination_remover, subs_sanitization_gate
from whisperjav.modules.srt_postprocessing import SRTPostProcessor
from whisperjav.modules.subtitle_sanitizer import _HAS_LINGUISTIC_CONTENT
from whisperjav.config.sanitization_constants import CrossSubtitleConstants
import requests

assert not subs_sanitization_gate.relaxed()
assert CrossSubtitleConstants().DEDUP_THRESHOLD==3 and CrossSubtitleConstants().MAX_GAP_MS==600
enc=lambda s:base64.b64encode(s.encode()).decode()
mk=lambda idx,a,b,text,pos="":pysrt.SubRipItem(index=idx,start=pysrt.SubRipTime(milliseconds=a),
                                            end=pysrt.SubRipTime(milliseconds=b),text=text,position=pos)
pack=lambda rows:";".join(",".join((str(r.index),str(r.start.ordinal),str(r.end.ordinal),enc(r.text),enc(r.position))) for r in rows)
r=random.Random(1829)
texts=["今日は雨です。","おはよう","ぷ", "あ…","…","　", "いぬ", "A😀","ふる", "は？？",
       "Ａ", "１２", "é", "Привет", "한글", "عربة", "שלום", "测试", "アア", "Ω", "👀", "お茶","笑います。"]
ling = texts+[chr(r.choice([r.randrange(0,0xd800),r.randrange(0xe000,0x10000),r.randrange(0x10000,0x10ffff)])) for _ in range(4_000)]
def refuse(*a,**k):raise requests.exceptions.ConnectionError("network deliberately disabled for oracle")

requests.get=refuse
types.SimpleNamespace()
logging.getLogger("whisperjav").setLevel(logging.ERROR)
cmds=["L "+enc(s) for s in ling]
expected=[str(int(bool(_HAS_LINGUISTIC_CONTENT.search(s)))) for s in ling]
with tempfile.TemporaryDirectory() as td:
    path=pathlib.Path(td)
    hallucination_remover.CACHE_DIR=path/"empty-cache"
    wrapper=SRTPostProcessor(language="ja")
    sanitizer=wrapper.cjk_sanitizer
    assert sanitizer is not None
    sanitizer.hallucination_remover.remove_hallucinations=lambda text,language:(text,[])
    sanitizer.repetition_cleaner.clean_repetitions=lambda text:(text,[])
    # Direct actual dedup method: difficult gaps, collisions, position flags and whitespace are legal at this slice.
    for i in range(600):
        rows=[]
        end=1200
        for k in range(r.randrange(17)):
            a=end+r.choice([-1,0,1,599,600,601,2000])
            end=a+r.randrange(10,1700)
            word=r.choice(("お茶", "お茶", "お茶", "　お茶 ","いぬ")) if i%2 else r.choice(texts)
            rows.append(mk(r.choice((k+1,k+1,k+2)),a,end,word,"A" if k%3 else ""))
        cmds.append("D "+pack(rows))
        expected.append(pack(sanitizer._deduplicate_sequential_lines(rows)))
    # Run actual public wrapper across media-like files with strict mode and the two text
    # transformers explicitly identity-isolated (scope is composition, not full cleanup).
    for n in range(45):
        rows=[]
        end=200
        for i in range(1,r.randrange(6,19)):
            a=max(0,end+r.choice([-60,0,599,600,800]))
            end=a+r.choice([100,800,2000,8000,13000])
            text=r.choice(texts if n%3 else ["お茶","お茶","お茶","ごはん","!!","て"])
            if text.strip():
                rows.append(mk(i,a,end,text,"X1:0"))
        inp=path/f"in-{n}.srt"; out=path/f"out-{n}.srt"
        pysrt.SubRipFile(items=rows).save(str(inp),encoding="utf-8")
        parsed=pysrt.open(str(inp),encoding="utf-8")
        got,_=wrapper.process(inp,out)
        cmds.append("F "+pack(parsed))
        expected.append(pack(pysrt.open(str(got),encoding="utf-8")))
actual=subprocess.check_output(sys.argv[1:],input="\n".join(cmds)+"\n",text=True).splitlines()
assert len(actual)==len(expected),(len(actual),len(expected))
assert actual==expected,next((i for i,(a,b) in enumerate(zip(actual,expected)) if a!=b),-1)
print(f"matched {len(ling)} actual symbol decisions, 600 duplicate batches and 45 actual Japanese wrapper SRT files with explicit identity text stages")
