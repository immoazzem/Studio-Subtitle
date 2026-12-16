import ast, base64, hashlib, json, re, sys, logging, subprocess, random
from pathlib import Path
repo=Path(sys.argv[1])
rules=repo/"whisperjav/data/hallucination_filters"
def checked(name, sha):
    p=rules/name; data=p.read_bytes(); assert hashlib.sha256(data).hexdigest()==sha
    return json.loads(data)
exact=set(checked("filter_list_v08.json","f9910400ba748f44c734d8ede0ba8f5b3d4d2367095e253d77aefcbc99dac262")["japanese"])
rules=checked("regexp_v09.json","46c614469216bd7c7f9853aad15d7087566b0711417a0f8af3a22e58dfa4aa95")["patterns"]
class Stub:
    MIN_CONFIDENCE_THRESHOLD=0.5
    def relaxed(self): return False
logging.disable(logging.CRITICAL)
scope=dict(re=re,logger=logging.getLogger(),gate=Stub())
upstream=(repo/"whisperjav/modules/hallucination_remover.py").read_bytes()
assert hashlib.sha1(f"blob {len(upstream)}".encode()+b"\0"+upstream).hexdigest()=="aa83ceab9598367f053a832cc1a237b9b62e7380"
tree=ast.parse(upstream)
names={"HallucinationRemover","_normalize_for_match","_SLICE_SYNTAX_RE","_EMOJI_RE","_NORMALIZATION_STRIP_CHARS"}
kept=[n for n in tree.body if getattr(n,"name",None) in names or (isinstance(n,ast.Assign) and isinstance(n.targets[0],ast.Name) and n.targets[0].id in names)]
exec(compile(ast.Module(body=kept,type_ignores=[]),"<pinned module>","exec",flags=0x1000000,dont_inherit=True),scope)
cls=scope["HallucinationRemover"]
obj=cls.__new__(cls);obj._exact_lists={"japanese":exact};obj._regex_patterns=rules;obj.primary_language="ja";obj.constants=Stub();obj._build_normalized_exact_lists()
samples=["", "   ","こんにちは", "（説明）", "「（説明）」", "（説明） 続きです", "次の駅です 🚆","ここまで","ご視聴ありがとうございました。","ABC　学校です。","おはようございます！", "おはよう　ございます！","wwwwwwwwwwwwwww","www ABC","\u0085学校です。\u0085","【】","[ ]","[{}]","♪", "★内容★","明日は雨かな？","いいいいいいいい？"]
rng=random.Random(88071)
parts=["学校","明日","電車","降ります","字幕","ご視聴","もう一度","いいい","えええ","「次」","🎈","…","　","　？","　！","。","ABC","０１","\n","（説明）"]
samples.extend("".join(rng.choices(parts,k=rng.randrange(1,7))) for _ in range(1200))
enc=lambda s:base64.b64encode(s.encode()).decode()
data=[str(len(exact)),*(enc(s) for s in sorted(exact)),str(len(rules)),*("|".join([enc(r["pattern"]),r["category"],str(r.get("confidence",.9)),enc(r.get("replacement",""))]) for r in rules),*(enc(x) for x in samples)]
k=subprocess.run(["java","-cp",sys.argv[2],"com.studiosubtitle.MainKt"],input="\n".join(data)+"\n",text=True,capture_output=True,check=True)
outputs=k.stdout.splitlines()
assert len(samples)==len(outputs)
mismatch=[i for i,x in enumerate(samples) if enc(obj.remove_hallucinations(x,"ja")[0])!=outputs[i]]
print(f"Strict Japanese bundled-resource differential: {len(samples)-len(mismatch)}/{len(samples)}; mismatch indices: {mismatch[:20]}; {len(rules)} ordered rules")
assert not mismatch
