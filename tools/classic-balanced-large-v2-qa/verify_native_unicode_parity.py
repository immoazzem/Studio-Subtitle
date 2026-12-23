"""Actual pinned Faster-Whisper tokenizer and find_alignment on legal synthetic DTW paths."""
import ast,hashlib,random,runpy,subprocess,sys
from pathlib import Path
from types import SimpleNamespace
import numpy as np
import tokenizers
root=Path(sys.argv[1]); upstream=Path(sys.argv[2]); args=sys.argv[3:]
assert tokenizers.__version__=="0.21.4"
pins={"tokenizer.py":"d75bbd7f207fca9d61b2bae7388e32b046f43019","transcribe.py":"51eb1c505bf1aa5d3a9fb5b7d2cd9811845b6558"}
for f,sha in pins.items():
    b=(upstream/f).read_bytes();assert hashlib.sha1(f"blob {len(b)}\0".encode()+b).hexdigest()==sha
for name,sha in [("vocabulary.txt","34ce3fe1c5041027b3f8d42912270993f986dbc4bb34cf27f951e34a1e453913"),("tokenizer.json","fb7b63191e9bb045082c79fd742a3106a12c99513ab30df4a0d47fa6cb6fd0ab")]:
    assert hashlib.sha256((root/name).read_bytes()).hexdigest()==sha
raw=tokenizers.Tokenizer.from_file(str(root/"tokenizer.json"))
tok=runpy.run_path(str(upstream/"tokenizer.py"))["Tokenizer"](raw,True,task="transcribe",language="ja")
v=(root/"vocabulary.txt").read_text("utf-8").splitlines()
assert len(v)==51865 and all(raw.id_to_token(i)==v[i] for i in range(tok.eot))
tree=ast.parse((upstream/"transcribe.py").read_text())
fn=next(n for n in ast.walk(tree) if isinstance(n,ast.FunctionDef) and n.name=="find_alignment")
ctx={"np":np};exec(compile(ast.Module(body=[fn],type_ignores=[]),"<pinned find_alignment>","exec",flags=0x1000000,dont_inherit=True),ctx)
oracle=ctx["find_alignment"]
visible=list(range(33,127))+list(range(161,173))+list(range(174,256));extra=[b for b in range(256) if b not in visible]
alphabet={b:chr(b) for b in visible};alphabet.update({b:chr(256+i) for i,b in enumerate(extra)})
byte_ids=lambda bs:[raw.token_to_id(alphabet[b]) for b in bs]
cases=[tok.encode(x) for x in ["今日はいい天気ですね。","明日、東京駅で会いましょう！","日本語とEnglishのテストです。","猫が窓のそばで寝ています。","A😀�B","😀�語","𠮷野家で食事","こんにちは！ café、বাংলা"]]
cases += [byte_ids(x) for x in [b"\xe3\x81\x82",b"\xed\xa0\x80",b"\xe3\x81",b"\xef\xbf\xbd","😀�".encode(),b"\xf0\x9f\x98\x80",b"\xc0\x80",b"\xe3\x81\x82A"]]
rng=random.Random(1937)
cases += [byte_ids(bytes(rng.randrange(256) for _ in range(rng.randint(1,16)))) for _ in range(100)]
assert all(ids and all(0<=x<tok.eot for x in ids) for ids in cases)
proc=subprocess.run(args,input="".join(",".join(map(str,x))+"\n" for x in cases),text=True,capture_output=True,check=True)
output=proc.stdout.splitlines();assert len(output)==len(cases),(len(output),len(cases),proc.stderr)
good=reject=groups=0
for ids,out in zip(cases,output):
    n=len(ids);frames=2*(2*n+1)
    path=[(r,f) for r in range(n) for f in (2*r,2*r+1)]+[(n,2*n)]
    probs=[float(np.float32((i%9+1)/10)) for i in range(n)]
    class FakeAlignment:
        def align(self,enc,prompt,text_tokens,num_frames,*,median_filter_width):
            assert text_tokens==[ids] and num_frames==frames and median_filter_width==7
            return [SimpleNamespace(alignments=path,text_token_probs=probs)]
    # The pinned oracle intentionally drops the last Unicode group, assuming it is EOT.
    # If malformed input made it omit real tokens, we fail closed rather than silently lose them.
    words,=oracle(SimpleNamespace(model=FakeAlignment(),tokens_per_second=50),tok,[ids],None,frames)
    covered=[t for w in words for t in w["tokens"]]
    complete=covered==ids and "".join(w["word"] for w in words)==raw.decode(ids)
    if not complete:
        assert out=="REJECT",(ids,out,words);reject+=1;continue
    bits=out.split("\t");assert bits[0]=="OK" and len(bits)==len(words)+1,(ids,out,words)
    for field,w in zip(bits[1:],words):
        ts,h,start,end,conf=field.split(";")
        assert list(map(int,ts.split(",")))==w["tokens"]
        assert bytes.fromhex(h).decode()==w["word"],(ids,field,w)
        assert int(start)==round(w["start"]*1000) and int(end)==round(w["end"]*1000)
        assert abs(float(conf)-float(w["probability"]))<1e-7
    good+=1;groups+=len(words)
print(f"PINNED_UNICODE_DTW_PARITY cases={len(cases)} matched={good} incomplete_rejected={reject} words={groups} vocab_text_ids={tok.eot}")
