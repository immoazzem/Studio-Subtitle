import ast, base64, os, pathlib, random, subprocess, sys, tempfile, types
import pysrt

src = pathlib.Path(sys.argv[1])
gate_src = pathlib.Path(sys.argv[2])
out = pathlib.Path(sys.argv[3])
src_text = src.read_text()
tree = ast.parse(src_text)
gate_tree = ast.parse(gate_src.read_text())
def assignments(tree):
    return {n.targets[0].id: n.value for n in tree.body if isinstance(n, ast.Assign) and isinstance(n.targets[0], ast.Name)}
ga = assignments(gate_tree)
assert ast.literal_eval(ga["DEFAULT"]) == "strict"
assert any(isinstance(n, ast.FunctionDef) and n.name == "spares" for n in gate_tree.body)

def literal(n):
    if isinstance(n, ast.Call) and isinstance(n.func,ast.Name) and n.func.id in ("list", "set"):
        return list(ast.literal_eval(n.args[0]))
    return ast.literal_eval(n)
a = assignments(tree)
a.update({n.target.id:n.value for n in tree.body if isinstance(n,ast.AnnAssign) and isinstance(n.target,ast.Name)})
table = {k:literal(a[k]) for k in ("SOUND_KANA","PUNCTUATION_CHARS","_SINGLE_CHAR_PARTICLES")}
evidence = sum((literal(a[k]) for k in ("_MULTI_CHAR_PARTICLES","_VERB_ENDINGS","_QUESTION_MARKERS","_COMMON_WORDS","_DIALOGUE_INTERJECTIONS")), [])
def qs(s):
    import json
    return json.dumps(s, ensure_ascii=False).replace("$", "\\$")
data = "package studio.cleanup.oracle\ninternal object ClassicGateTables {\n" + "".join(
    f"    val {k} = {qs(''.join(table[v]))}\n" for k,v in [
        ("sound","SOUND_KANA"),("punctuation","PUNCTUATION_CHARS"),("singleParticles","_SINGLE_CHAR_PARTICLES")]) + (
    "    val evidence = listOf(\n        " + ", ".join(qs(x) for x in sorted(set(evidence))) + "\n    )\n}\n")
(out/"Tables.kt").write_text(data)
if len(sys.argv) <= 4:
    sys.exit(0)

# Load the original pinned module with only logger and strict passthrough disabled.
import logging
def mod(name):
    m=types.ModuleType(name)
    sys.modules[name]=m
    return m
w, modules = mod("whisperjav"), mod("whisperjav.modules")
utils, logger=mod("whisperjav.utils"),mod("whisperjav.utils.logger")
logger.logger=logging.getLogger("gate-oracle")
gate=mod("whisperjav.modules.subs_sanitization_gate")
modules.subs_sanitization_gate=gate
# Retain the real gate behavior and default, only intercept non-default branches to detect accidental use.
nodes=[n for n in gate_tree.body if isinstance(n,ast.FunctionDef) and n.name in ("current","relaxed","words","is_words","spares")]
gate.__dict__.update(os=os,Tuple=__import__("typing").Tuple,ENV="WHISPERJAV_TEST_STRICT_MODE",DEFAULT="strict",CHOICES=("strict","relaxed"),JAPANESE="ja")
os.environ.pop(gate.ENV,None)
exec(compile(ast.fix_missing_locations(ast.Module(body=nodes,type_ignores=[])),str(gate_src),"exec"),gate.__dict__)
assert not gate.relaxed()
ns={}
exec(compile(src_text,str(src),"exec"),ns)
case=["", "　", "あ", "あ…", "おおおお", "こんにちは", "ふる", "山", "カ", "ア・エ",
      "あ？", "あ！", "あ\n今日は雨です", "あ\nHELLO","HELLO", "あ😀", "は", "あは",
      "え\u0085お", "あ\u2029英語", "あ\u001cい", "あ\r\nこんにちは", " ", "😀",
      "は\u2000", "あ\tあ", "う\u000bよ", "ＦＩＬＥ", "嘘", "おい！", "すぐ", "ぷちぷち", "ぷ", "ふくろ"]
rng=random.Random(118)
alphabet="ぁぃぅぇぉあいうえおはひふへほんっーアエニ学雨へ森。…♪！？ ?x😀\n\r\u2028\u3000\t"
case.extend("".join(rng.choice(alphabet) for _ in range(rng.randint(0,24))) for __ in range(4500))
expected=[("DROP_EMPTY" if not s.strip() else "DROP_SOUND" if ns["_should_remove_entry"](s) else "KEEP") for s in case]
feed="".join(base64.b64encode(s.encode()).decode()+"\n" for s in case)
actual=subprocess.check_output(sys.argv[4:], input=feed, text=True).splitlines()
assert actual == expected, next(((i,a,b) for i,(a,b) in enumerate(zip(actual,expected)) if a!=b), (len(actual),len(expected)))
with tempfile.TemporaryDirectory() as td:
    raw=pathlib.Path(td)/"neutral.srt"
    pysrt.SubRipFile(items=[pysrt.SubRipItem(index=i,start={"seconds":i},end={"seconds":i+1},text=x)
                           for i,x in enumerate(["今日は雨です", "あ…", "こんにちは", "あ\n英語です", "ぷ"],1)]).save(str(raw))
    stats=ns["NonlinguisticUtteranceFilter"]().filter_srt_file(raw)
    assert stats == {"original_count":5,"dropped_nonlinguistic":2,"dropped_empty":0,"final_count":3}
    assert [x.index for x in pysrt.open(str(raw))]==[1,2,3]
counts={k:expected.count(k) for k in ("KEEP","DROP_EMPTY","DROP_SOUND")}
print(f"strict file gate parity: {len(case)} neutral entries {counts}; original pysrt on-disk renumber verified")

