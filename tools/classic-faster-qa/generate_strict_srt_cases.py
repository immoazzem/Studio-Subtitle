#!/usr/bin/env python3
"""Full pinned offline WhisperJAV strict CJK SRT sanitizer oracle (synthetic text only)."""
import base64,hashlib,json,logging,os,random,sys,tempfile
from pathlib import Path
from importlib.metadata import version

source=Path(sys.argv[1]).resolve()
assets=Path(sys.argv[2]).resolve()
work=Path(sys.argv[3]).resolve()
work.mkdir(parents=True,exist_ok=True)
PINS={
"whisperjav/config/sanitization_config.py":"df8b0bcf7e35e7a1a7fdfa758eb671a89329308ee362fdbfb487b6d478a080d2",
"whisperjav/config/sanitization_constants.py":"34737f397fcfcc299e34b58a01ba2a22d90b7ca8078307809469aca5a004a375",
"whisperjav/data/hallucination_filters/filter_list_v08.json":"f9910400ba748f44c734d8ede0ba8f5b3d4d2367095e253d77aefcbc99dac262",
"whisperjav/data/hallucination_filters/regexp_v09.json":"46c614469216bd7c7f9853aad15d7087566b0711417a0f8af3a22e58dfa4aa95",
"whisperjav/modules/cross_subtitle_processor.py":"9c235d27a2442398f1928b4d2a1a8b1b075a84a1fa4d37782ad10c20f7d827f3",
"whisperjav/modules/hallucination_remover.py":"9ecc7070a2bcc25cad443dc787842a8e39da98caf54500cb26f33a7a95d04678",
"whisperjav/modules/repetition_cleaner.py":"a15197e37f79298ca3f16f67b27de6f65ee3aaf9e257735adcf05b7e1d83e2f8",
"whisperjav/modules/subs_sanitization_gate.py":"f2e87b930f2c5fce36f7a96aaf0806c0ff8d9cc09e4e545c8953799dcd346c8a",
"whisperjav/modules/subtitle_pipeline/cleaners/nonlinguistic_utterance_filter.py":"ce11827f3c6f98525f1589f2e5ca69a6a4c122335f5c5fd3add03d96fd8febf6",
"whisperjav/modules/subtitle_sanitizer.py":"8276f470a19b0b67813444777fc120fcd03fa8cb2660aec567ae32be20b8fa5c",
"whisperjav/modules/timing_adjuster.py":"ab7ce601a019ede36bbfaf1e0de946ceff9870baab4e0b50fb4ff3c7e8528702"}
for name,digest in PINS.items():assert hashlib.sha256((source/name).read_bytes()).hexdigest()==digest,name
for name,expected in {"numpy":"2.5.2","pysrt":"1.1.2","regex":"2026.7.19","requests":"2.34.2","chardet":"7.6.0"}.items():
    assert version(name)==expected,(name,version(name))
sys.path.insert(0,str(source))
os.environ["WHISPERJAV_SUBS_SANITIZATION_GATE"]="strict"
import requests,pysrt
# Any unexpected network access is a hard oracle failure, even if the source catches it.
net=[]
def no_network(*a,**k):
    net.append(str(a[0]) if a else "unknown")
    raise RuntimeError("unexpected oracle network request")
requests.get=no_network
from whisperjav.config.sanitization_config import SanitizationConfig
from whisperjav.modules.subtitle_sanitizer import SubtitleSanitizer
from whisperjav.modules.subtitle_pipeline.cleaners.nonlinguistic_utterance_filter import NonlinguisticUtteranceFilter
from whisperjav.modules import subs_sanitization_gate as gate

class Capture(logging.Handler):
    def __init__(self):
        super().__init__(logging.WARNING);self.records=[]
    def emit(self,record):self.records.append((record.levelno,record.getMessage()))
hook=Capture()
logger=logging.getLogger("studio-pinned-whisperjav-reference")
logger.handlers=[hook];logger.propagate=False;logger.setLevel(logging.WARNING)

filter_path=source/"whisperjav/data/hallucination_filters/filter_list_v08.json"
rule_path=source/"whisperjav/data/hallucination_filters/regexp_v09.json"
up_exact=json.loads(filter_path.read_text())["japanese"];up_rules=json.loads(rule_path.read_text())["patterns"]
app_exact=json.loads((assets/"ja-v08.json").read_text());app_rules=json.loads((assets/"rules-v09.json").read_text())
fields=["pattern","category","confidence","replacement"]
assert app_exact==up_exact and len(app_rules)==len(up_rules) and all(
    all(x.get(k,"")==y.get(k,"") for k in fields) for x,y in zip(app_rules,up_rules))
config=SanitizationConfig(enable_exact_matching=True,enable_repetition_cleaning=True,repetition_threshold=2,
    min_subtitle_duration=.5,max_subtitle_duration=7.,primary_language="ja",
    hallucination_exact_list_url=str(filter_path),hallucination_regex_patterns_url=str(rule_path),
    preserve_original_file=True,save_original=True,save_artifacts=True,exit_on_error=True)
sanitizer=SubtitleSanitizer(config)
assert sanitizer.hallucination_remover._exact_lists["japanese"]==set(up_exact)
assert sanitizer.hallucination_remover._regex_patterns==up_rules
assert gate.current()=="strict"
def enc(s):return base64.b64encode(s.encode("utf-8")).decode("ascii")
def rows(items):return ";".join(",".join([str(s.index),str(s.start.ordinal),str(s.end.ordinal),enc(s.text),enc(s.position)]) for s in items)
def item(i,start,end,text):
    return pysrt.SubRipItem(index=i,start=pysrt.SubRipTime.from_ordinal(start),end=pysrt.SubRipTime.from_ordinal(end),text=text)
rng=random.Random(186271)
alphabet=["おはようございます","本日は会議です。","よろしくお願いします","明日は学校に行きます","今日は晴れています","日本語の勉強",
    "はい","そうですね","あの","うん。","ああ","ええ","呼吸","んっ","はあ","あっ、えっ","ん、うん、ん",
    "ありがとう","ありがとうありがとうありがとう","はいはいはいはい","そうそうそうそう",
    "ご視聴ありがとうございました","www","OK","笑","（説明）","「こんにちは」","(注記) サンプルの本文",
    "A B C","本文\n次の行","「」","😀","音量♪","ひらがな","カタカナ","漢字かな","abc123",
    "この本です。","きのうの予定は？","A.","あの、これは何ですか？","中学生が発表しています","テストテストテストテスト",
    "とても長い日本語の文章を短い時間で読めるかどうか確認する例です"]
fixtures=[
    [(0,800,"本日は会議です。"),(850,1600,"本日は会議です。"),(1650,2450,"本日は会議です。"),(2500,3800,"明日は学校に行きます")],
    [(0,1000,"ご視聴ありがとうございました"),(1200,2100,"本文です"),(2200,2600,"www"),(2650,3600,"明日もよろしくお願いします")],
    [(0,80,"とても長い日本語の文章を短い時間で読めるかどうか確認する例です"),(100,800,"あの"),(850,1000,"学校")],
    [(0,10000,"本日は会議です"),(10005,14000,"こんにちは"),(13900,15200,"テストテストテストテスト")],
    [(0,800,"www"),(900,1600,"（説明）"),(1800,2400,"😀"),(2500,3000,"OK")],
]
for i in range(115):
    parts=[];t=0
    for j in range(rng.randrange(1,13)):
        t=max(0,t+rng.choice([-150,0,50,250,599,600,700,1100]))
        duration=rng.choice([20,80,120,250,499,500,501,1000,2300,6999,7000,7001,10000])
        text=rng.choice(alphabet)
        if j>0 and i%6==0:text=parts[-1][2]
        parts.append((t,t+duration,text));t+=duration
    fixtures.append(parts)
lines=["# case / raw rows / actual pinned strict cleaned rows (index,start,end,base64 text,base64 position)"]
for i,case in enumerate(fixtures):
    p=work/f"fixture-{i:03d}.srt"
    pysrt.SubRipFile(items=[item(j+1,*row) for j,row in enumerate(case)]).save(str(p),encoding="utf-8")
    old=p.read_bytes();original=list(pysrt.open(str(p),encoding="utf-8"))
    gate.reset_file()
    result=sanitizer.process(p)
    assert p.read_bytes()==old,"raw subtitle was modified"
    assert result.sanitized_path!=p and result.sanitized_path.is_file()
    NonlinguisticUtteranceFilter().filter_srt_file(result.sanitized_path)
    cleaned=list(pysrt.open(str(result.sanitized_path),encoding="utf-8")) if result.sanitized_path.stat().st_size else []
    assert p.read_bytes()==old
    lines.append("\t".join([str(i),rows(original),rows(cleaned)]))
assert not net,net
assert not [r for r in hook.records if r[0]>=logging.ERROR],hook.records
(work/"strict-srt-cases.tsv").write_text("\n".join(lines)+"\n",encoding="utf-8")
(work/"strict-srt-assets.tsv").write_text("\n".join(["E\t"+enc(x) for x in app_exact]+[
    "\t".join(["P",enc(x["pattern"]),enc(x.get("category","")),str(x.get("confidence",0)),enc(x.get("replacement",""))]) for x in app_rules])+"\n",encoding="utf-8")
print(f"PINNED_STRICT_SRT: {len(fixtures)} fixtures, {len(app_exact)} exact Japanese entries, {len(app_rules)} fully matching regex rules, no network, raw files unchanged.",flush=True)
