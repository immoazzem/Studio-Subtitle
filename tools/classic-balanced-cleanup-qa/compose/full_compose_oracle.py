import ast,base64,hashlib,json,logging,os,pathlib,random,subprocess,sys,tempfile,types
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

    assets=pathlib.Path(hallucination_remover.__file__).resolve().parents[1]/"data/hallucination_filters"
    def asset(name,sha):
        data=(assets/name).read_bytes()
        assert hashlib.sha256(data).hexdigest()==sha
        return json.loads(data)
    exact=set(asset("filter_list_v08.json","f9910400ba748f44c734d8ede0ba8f5b3d4d2367095e253d77aefcbc99dac262")["japanese"])
    rules=asset("regexp_v09.json","46c614469216bd7c7f9853aad15d7087566b0711417a0f8af3a22e58dfa4aa95")["patterns"]
    assert exact == sanitizer.hallucination_remover._exact_lists["japanese"]
    assert rules == sanitizer.hallucination_remover._regex_patterns
    assert all("bundled" in x for x in sanitizer.hallucination_remover._load_sources)
    header=["C",str(len(exact)),*(enc(s) for s in sorted(exact)),str(len(rules)),
        *("|".join([enc(z["pattern"]),z["category"],str(z.get("confidence",.9)),enc(z.get("replacement",""))]) for z in rules)]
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
    # Full strict Japanese offline composition with actual checked bundled data.
    mixed=["（説明）","ご視聴ありがとうございました。","学校です。 🍎","きくきくきくきく","花。花。花。","かーーーーーー",
           "今日は天気です。"*20,"（説明） 続き","www ABC","え！","日本語とEnglishです。","明日\nいぬが来ます", "雨" * 220]
    for n in range(128):
        rows=[]
        end=200
        for i in range(1,r.randrange(6,19)):
            a=max(0,end+r.choice([-60,0,599,600,800]))
            end=a+r.choice([100,800,2000,8000,13000])
            text=r.choice(texts+mixed if n%3 else ["お茶","お茶","お茶","ごはん","!!","て"])
            if text.strip():
                rows.append(mk(i,a,end,text,"X1:0"))
        inp=path/f"in-{n}.srt"; out=path/f"out-{n}.srt"
        pysrt.SubRipFile(items=rows).save(str(inp),encoding="utf-8")
        parsed=pysrt.open(str(inp),encoding="utf-8")
        got,_=wrapper.process(inp,out)
        cmds.append("B "+pack(parsed))
        expected.append(pack(pysrt.open(str(got),encoding="utf-8")))
wire="\n".join(header+cmds)+"\n"
if sys.argv[1:2] == ["--emit"]:
    target=pathlib.Path(sys.argv[2])
    target.mkdir(parents=True,exist_ok=True)
    (target/"input.txt").write_text(wire,encoding="utf-8")
    (target/"expected.txt").write_text("\n".join(expected)+"\n",encoding="utf-8")
    assert len(sys.argv)==3
    print(f"Generated neutral strict oracle: {len(expected)} output rows")
    sys.exit(0)
actual=subprocess.check_output(sys.argv[1:],input=wire,text=True).splitlines()
assert len(actual)==len(expected),(len(actual),len(expected))
assert actual==expected,next((i for i,(a,b) in enumerate(zip(actual,expected)) if a!=b),-1)
print(f"matched {len(ling)} actual symbol decisions, 600 duplicate batches and 128 actual strict offline Japanese wrapper SRT files")
